package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.config.RecommendProperties;
import com.kaoyan.platform.dto.SchoolDetailVO;
import com.kaoyan.platform.dto.SchoolListItem;
import com.kaoyan.platform.entity.AdmissionData;
import com.kaoyan.platform.entity.MajorEnrollment;
import com.kaoyan.platform.entity.SchoolInfo;
import com.kaoyan.platform.mapper.AdmissionDataMapper;
import com.kaoyan.platform.mapper.MajorEnrollmentMapper;
import com.kaoyan.platform.mapper.SchoolInfoMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 院校信息展示与筛选。
 * 分页与过滤全部下推到 SQL：招生条件按条件类型选择「相关 EXISTS 点查」或「DISTINCT 命中院校 ID + IN 分页」
 * （见 {@code SchoolInfoMapper#selectSchoolPage}），当前页只加载该页院校的招生展示行、录取数据与收藏状态。
 * 专业名称模糊搜索走「专业名称字典内存预过滤 + SQL IN 回表」，不对全量招生行做 LIKE（见 {@link MajorDictService}）。
 */
@Service
@RequiredArgsConstructor
public class SchoolService {

    private final SchoolInfoMapper schoolMapper;
    private final MajorEnrollmentMapper enrollmentMapper;
    private final AdmissionDataMapper admissionMapper;
    private final BehaviorService behaviorService;
    private final MajorDictService majorDictService;
    private final RecommendProperties props;

    private static final java.util.regex.Pattern EVAL_GRADE = java.util.regex.Pattern.compile("^[A-C][+-]?$");

    /**
     * 院校分页筛选。
     * keyword 匹配院校名称；province/level 精确匹配；eval（学科评估档位，如 A+，兼容 0812:A+ 历史数据）按档位匹配，
     * 非法档位直接拒绝（审查 P2-9）；majorCode 前缀匹配（如 0812）；majorName 专业名称模糊匹配；
     * mldm 门类代码（如 08）；xxfs 学习方式（全日制/非全日制）；initialExam 包含匹配（如 408）；
     * year 为招生年度，未指定时取该专业最新年度。
     */
    public Map<String, Object> page(int pageNo, int pageSize, String keyword, String province,
                                    String level, String eval, String majorCode, String initialExam, Integer year,
                                    String mldm, String xxfs, String majorName, Long userId) {
        boolean hasEnrollmentFilter = notBlank(majorCode) || notBlank(initialExam) || year != null
                || notBlank(mldm) || notBlank(xxfs) || notBlank(majorName);

        if (notBlank(eval)) {
            String grade = eval.trim();
            if (!EVAL_GRADE.matcher(grade).matches()) {
                throw new BizException("学科评估档位格式不正确，应为 A+ / A / A- / B+ / B / B- / C+ / C / C- 之一");
            }
            eval = grade;
        }

        // 专业名称模糊匹配：先用内存字典（去重专业名）过滤出命中名称，SQL 侧以 IN 回表（非空保证）。
        // 无任何名称命中时直接返回空页；命中名称过多（关键词过泛，如单字）时明确报错，避免 IN 列表参数爆炸与查询退化（P2-6）。
        List<String> majorNames = null;
        if (notBlank(majorName)) {
            String kw = majorName.trim();
            majorNames = majorDictService.matchNames(kw);
            if (majorNames.isEmpty()) {
                return emptyPage(pageNo, pageSize);
            }
            if (majorNames.size() > props.getMajorNameMaxNames()) {
                throw new BizException("专业名称关键词「" + kw + "」过于宽泛（命中 " + majorNames.size()
                        + " 个专业名称），请补充更精确的关键词（如“计算机”“软件工程”）");
            }
        }
        // 初试科目包含匹配：同样先按去重科目文本字典过滤再 IN 回表（替代无索引 LIKE，P1-5）
        List<String> examNames = null;
        if (notBlank(initialExam)) {
            String kw = initialExam.trim();
            examNames = majorDictService.matchExamNames(kw);
            if (examNames.isEmpty()) {
                return emptyPage(pageNo, pageSize);
            }
            if (examNames.size() > props.getInitialExamMaxNames()) {
                throw new BizException("初试科目关键词「" + kw + "」过于宽泛（命中 " + examNames.size()
                        + " 个科目），请补充更精确的科目名称或代码");
            }
        }

        // 招生条件下推方式二选一：
        // - 门类 / 年度（及其组合）：条件等值、命中面广且可由 (mldm, school_id) 索引点查 → 相关 EXISTS 由 school_info 侧逐校判定；
        // - 专业代码前缀 / 专业名称 / 初试科目 / 学习方式：相关 EXISTS 会逐校扫完该校全部招生行再判定不存在
        //   （审查 P2-8 实测 14 万行下 majorCode=9999 空结果 1.2s、majorCode=0812 126ms），
        //   故先 SQL 侧 DISTINCT 出命中院校 ID（走 (major_code, school_id) 等覆盖索引，5~10ms），再以 id IN (...) 分页。
        boolean useExists = hasEnrollmentFilter && !notBlank(majorCode) && !notBlank(majorName)
                && !notBlank(initialExam) && !notBlank(xxfs);
        List<Long> schoolIds = null;
        if (hasEnrollmentFilter && !useExists) {
            schoolIds = enrollmentMapper.selectSchoolIdsByEnrollment(
                    majorCode, examNames, year, mldm, xxfs, majorNames);
            if (schoolIds.isEmpty()) {
                return emptyPage(pageNo, pageSize);
            }
        }

        IPage<SchoolInfo> page = schoolMapper.selectSchoolPage(new Page<>(pageNo, pageSize),
                keyword, province, level, eval, majorCode, year, mldm, useExists, schoolIds);
        List<SchoolInfo> schools = page.getRecords();
        if (schools.isEmpty()) {
            return pageResult(page, List.of());
        }

        // 当前页院校（最多 50 所）在 SQL 侧用窗口函数各取一条展示行 + 命中专业数，不再加载每校全部专业行到 Java 挑选
        List<Long> pageSchoolIds = schools.stream().map(SchoolInfo::getId).toList();
        Map<Long, MajorEnrollment> picked = enrollmentMapper.pickForSchools(
                        pageSchoolIds, majorCode, examNames, year, mldm, xxfs, majorNames)
                .stream().collect(Collectors.toMap(MajorEnrollment::getSchoolId, e -> e));

        List<Long> enrollmentIds = picked.values().stream().map(MajorEnrollment::getId).toList();
        Map<Long, List<AdmissionData>> admissionMap = loadAdmissions(enrollmentIds);
        Set<Long> favIds = behaviorService.favoriteSchoolIds(userId, pageSchoolIds);

        List<SchoolListItem> items = new ArrayList<>();
        for (SchoolInfo s : schools) {
            MajorEnrollment e = picked.get(s.getId());
            int majorCount = e == null || e.getMajorCount() == null ? 0 : e.getMajorCount();
            if (e == null) {
                // 仅有院校基础信息、尚无招生专业记录时仍展示院校本身，招生字段留空，
                // 保证 total 与 records 条数一致（不产生分页空洞）。
                items.add(new SchoolListItem(s.getId(), s.getName(), s.getProvince(), s.getCity(),
                        s.getLevel(), s.getType(), s.getDisciplineEval(), null, null, null, null, null, null, null, null,
                        null, favIds.contains(s.getId()), majorCount));
                continue;
            }
            List<AdmissionData> recent = recentYears(admissionMap.getOrDefault(e.getId(), List.of()));
            AdmissionData latest = recent.isEmpty() ? null : recent.get(recent.size() - 1);
            items.add(new SchoolListItem(s.getId(), s.getName(), s.getProvince(), s.getCity(),
                    s.getLevel(), s.getType(), s.getDisciplineEval(), e.getYear(), e.getMajorCode(), e.getMajorName(),
                    e.getInitialExam(), e.getRetestExam(), e.getPlanNum(),
                    latest == null ? null : latest.getScoreLine(),
                    latest == null ? null : latest.getYear(),
                    avgRatio(recent), favIds.contains(s.getId()), majorCount));
        }
        return pageResult(page, items);
    }

    /** 详情接口（兼容旧调用）：默认仅返回该校最新招生年度目录（审查 P3-1） */
    public SchoolDetailVO detail(Long schoolId, Long userId) {
        return detail(schoolId, userId, null, null);
    }

    /**
     * 院校详情（按年度/门类过滤，审查 P3-1）。
     *
     * <p>全量目录下单校可达上百条专业行、每条附带全部录取数据，一次返回完整 JSON 会让首屏载荷升到数百 KB。
     * 因此默认只返回该校<b>最新招生年度</b>的目录；可传 {@code year} 指定年度、{@code year <= 0} 查看全部年度，
     * 或传 {@code mldm} 只看某门类；并设单次返回行数上限 {@code detail-max-enrollments}。
     * 响应附带 {@code availableYears}（该校有目录的年度列表，降序）与 {@code truncated}（是否因上限截断）。</p>
     */
    public SchoolDetailVO detail(Long schoolId, Long userId, Integer year, String mldm) {
        SchoolInfo school = schoolMapper.selectById(schoolId);
        if (school == null) {
            throw new BizException("院校不存在");
        }
        SchoolDetailVO vo = new SchoolDetailVO();
        vo.setSchool(school);
        vo.setFavorited(behaviorService.favoriteSchoolIds(userId, List.of(schoolId)).contains(schoolId));

        List<MajorEnrollment> yearsRows = enrollmentMapper.selectList(new LambdaQueryWrapper<MajorEnrollment>()
                .select(MajorEnrollment::getYear)
                .eq(MajorEnrollment::getSchoolId, schoolId)
                .groupBy(MajorEnrollment::getYear)
                .orderByDesc(MajorEnrollment::getYear));
        List<Integer> availableYears = yearsRows.stream().map(MajorEnrollment::getYear)
                .filter(java.util.Objects::nonNull).distinct().toList();
        vo.setAvailableYears(availableYears);

        Integer latestYear = availableYears.isEmpty() ? null : availableYears.get(0);
        Integer effectiveYear = year == null ? latestYear : (year <= 0 ? null : year);

        LambdaQueryWrapper<MajorEnrollment> qw = new LambdaQueryWrapper<MajorEnrollment>()
                .eq(MajorEnrollment::getSchoolId, schoolId)
                .eq(effectiveYear != null, MajorEnrollment::getYear, effectiveYear)
                .eq(notBlank(mldm), MajorEnrollment::getMldm, mldm)
                .orderByDesc(MajorEnrollment::getYear)
                .orderByAsc(MajorEnrollment::getMajorCode)
                .orderByAsc(MajorEnrollment::getId);
        int max = Math.max(1, props.getDetailMaxEnrollments());
        List<MajorEnrollment> enrollments = enrollmentMapper.selectList(qw.last("LIMIT " + (max + 1)));
        vo.setTruncated(enrollments.size() > max);
        if (enrollments.size() > max) {
            enrollments = enrollments.subList(0, max);
        }
        vo.setYear(effectiveYear);

        Map<Long, List<AdmissionData>> admissionMap = loadAdmissions(
                enrollments.stream().map(MajorEnrollment::getId).toList());
        List<SchoolDetailVO.EnrollmentVO> vos = new ArrayList<>();
        for (MajorEnrollment e : enrollments) {
            SchoolDetailVO.EnrollmentVO ev = new SchoolDetailVO.EnrollmentVO();
            ev.setId(e.getId());
            ev.setYear(e.getYear());
            ev.setMajorCode(e.getMajorCode());
            ev.setMajorName(e.getMajorName());
            ev.setDwzymc(e.getDwzymc());
            ev.setXxfs(e.getXxfs());
            ev.setMldm(e.getMldm());
            ev.setMlmc(e.getMlmc());
            ev.setYjxkdm(e.getYjxkdm());
            ev.setYjxkmc(e.getYjxkmc());
            ev.setInitialExam(e.getInitialExam());
            ev.setRetestExam(e.getRetestExam());
            ev.setRetestNote(e.getRetestNote());
            ev.setPlanNum(e.getPlanNum());
            ev.setTuition(e.getTuition());
            ev.setDataSource(e.getDataSource());
            List<AdmissionData> all = admissionMap.getOrDefault(e.getId(), List.of()).stream()
                    .sorted(Comparator.comparing(AdmissionData::getYear)).collect(Collectors.toList());
            ev.setAdmissions(all);
            List<AdmissionData> recent = recentYears(all);
            ev.setAvgScoreLine((int) recent.stream()
                    .filter(a -> a.getScoreLine() != null)
                    .mapToInt(AdmissionData::getScoreLine).average().orElse(0));
            ev.setAvgRatio(avgRatio(recent));
            vos.add(ev);
        }
        vo.setEnrollments(vos);
        return vo;
    }

    private Map<Long, List<AdmissionData>> loadAdmissions(List<Long> enrollmentIds) {
        if (enrollmentIds.isEmpty()) {
            return Map.of();
        }
        return admissionMapper.selectList(new LambdaQueryWrapper<AdmissionData>()
                        .in(AdmissionData::getEnrollmentId, enrollmentIds)
                        .orderByAsc(AdmissionData::getYear))
                .stream().collect(Collectors.groupingBy(AdmissionData::getEnrollmentId));
    }

    /** 取近 N 年（按年度升序） */
    private List<AdmissionData> recentYears(List<AdmissionData> sortedByYearAsc) {
        int n = Math.max(1, props.getRecentYears());
        if (sortedByYearAsc.size() <= n) {
            return sortedByYearAsc;
        }
        return sortedByYearAsc.subList(sortedByYearAsc.size() - n, sortedByYearAsc.size());
    }

    private Double avgRatio(List<AdmissionData> ads) {
        double sum = 0;
        int n = 0;
        for (AdmissionData a : ads) {
            if (a.getApplyNum() != null && a.getApplyNum() > 0 && a.getActualNum() != null && a.getActualNum() > 0) {
                sum += (double) a.getApplyNum() / a.getActualNum();
                n++;
            }
        }
        return n == 0 ? null : Math.round(sum / n * 10) / 10.0;
    }

    private boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private Map<String, Object> pageResult(IPage<SchoolInfo> page, List<SchoolListItem> items) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", page.getTotal());
        result.put("pageNo", page.getCurrent());
        result.put("pageSize", page.getSize());
        result.put("records", items);
        return result;
    }

    private Map<String, Object> emptyPage(int pageNo, int pageSize) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", 0);
        result.put("pageNo", pageNo);
        result.put("pageSize", pageSize);
        result.put("records", List.of());
        return result;
    }

}
