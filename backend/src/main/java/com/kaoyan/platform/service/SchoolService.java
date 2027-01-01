package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
 * 分页与过滤全部下推到 SQL：先按招生条件筛出院校 ID，再对 school_info 分页，
 * 最后只加载当前页院校的招生记录、录取数据与收藏状态（避免全表扫描与 N+1 查询）。
 * 专业名称模糊搜索走「专业名称字典内存预过滤 + SQL IN 回表」，不对全量招生行做 LIKE。
 */
@Service
@RequiredArgsConstructor
public class SchoolService {

    private final SchoolInfoMapper schoolMapper;
    private final MajorEnrollmentMapper enrollmentMapper;
    private final AdmissionDataMapper admissionMapper;
    private final BehaviorService behaviorService;
    private final RecommendProperties props;

    /**
     * 专业名称字典（去重专业名列表，按目录校验间隔刷新）：把列表「专业名称模糊搜索」从
     * 对全量招生行做 LIKE 的全表扫描，改为「内存字典预过滤 + SQL IN 回表」，耗时与总行数无关。
     */
    private volatile List<String> majorNameDict = List.of();
    private volatile long majorNameDictLoadedAt;

    /**
     * 院校分页筛选。
     * keyword 匹配院校名称；province/level 精确匹配；eval（学科评估等级，兼容 0812:A+ / 纯档位）按档位匹配；
     * majorCode 前缀匹配（如 0812）；majorName 专业名称模糊匹配；mldm 门类代码（如 08）；
     * xxfs 学习方式（全日制/非全日制）；initialExam 包含匹配（如 408）；year 为招生年度，未指定时取该专业最新年度。
     */
    public Map<String, Object> page(int pageNo, int pageSize, String keyword, String province,
                                    String level, String eval, String majorCode, String initialExam, Integer year,
                                    String mldm, String xxfs, String majorName, Long userId) {
        boolean hasEnrollmentFilter = notBlank(majorCode) || notBlank(initialExam) || year != null
                || notBlank(mldm) || notBlank(xxfs) || notBlank(majorName);

        // 专业名称模糊匹配：先用内存字典（去重专业名）过滤出命中名称，SQL 侧以 IN 回表（非空保证）。
        // 无任何名称命中时直接返回空页，不下发任何全表扫描查询。
        List<String> majorNames = null;
        if (notBlank(majorName)) {
            majorNames = majorNamesMatching(majorName);
            if (majorNames.isEmpty()) {
                return emptyPage(pageNo, pageSize);
            }
        }

        LambdaQueryWrapper<SchoolInfo> sqw = new LambdaQueryWrapper<SchoolInfo>()
                .like(notBlank(keyword), SchoolInfo::getName, keyword)
                .eq(notBlank(province), SchoolInfo::getProvince, province)
                .eq(notBlank(level), SchoolInfo::getLevel, level)
                .orderByAsc(SchoolInfo::getName);
        if (notBlank(eval)) {
            // 学科评估档位匹配：兼容「学科:档位」多学科格式（0812:A+ / 0812:A+;0835:B）与历史纯档位值
            sqw.and(w -> w.eq(SchoolInfo::getDisciplineEval, eval)
                    .or().apply("CONCAT(';', CONCAT(discipline_eval, ';')) LIKE CONCAT('%:', CONCAT({0}, ';%'))", eval));
        }

        if (hasEnrollmentFilter) {
            // 招生条件在 SQL 侧先取命中院校 ID（DISTINCT 投影，最多院校数行，不把全量专业行拉进内存），
            // 再对 school_info 分页（同条件在 count 与数据查询中复用同一份 ID 集合）。
            List<Long> schoolIds = enrollmentMapper.selectSchoolIdsByEnrollment(
                    majorCode, initialExam, year, mldm, xxfs, majorNames);
            if (schoolIds.isEmpty()) {
                return emptyPage(pageNo, pageSize);
            }
            sqw.in(SchoolInfo::getId, schoolIds);
        }

        Page<SchoolInfo> page = schoolMapper.selectPage(new Page<>(pageNo, pageSize), sqw);
        List<SchoolInfo> schools = page.getRecords();
        if (schools.isEmpty()) {
            return pageResult(page, List.of());
        }

        // 当前页院校（最多 50 所）在 SQL 侧用窗口函数各取一条展示行 + 命中专业数，不再加载每校全部专业行到 Java 挑选
        List<Long> pageSchoolIds = schools.stream().map(SchoolInfo::getId).toList();
        Map<Long, MajorEnrollment> picked = enrollmentMapper.pickForSchools(
                        pageSchoolIds, majorCode, initialExam, year, mldm, xxfs, majorNames)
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

    public SchoolDetailVO detail(Long schoolId, Long userId) {
        SchoolInfo school = schoolMapper.selectById(schoolId);
        if (school == null) {
            throw new BizException("院校不存在");
        }
        SchoolDetailVO vo = new SchoolDetailVO();
        vo.setSchool(school);
        vo.setFavorited(behaviorService.favoriteSchoolIds(userId, List.of(schoolId)).contains(schoolId));
        List<MajorEnrollment> enrollments = enrollmentMapper.selectList(
                new LambdaQueryWrapper<MajorEnrollment>()
                        .eq(MajorEnrollment::getSchoolId, schoolId)
                        .orderByDesc(MajorEnrollment::getYear));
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

    /**
     * 按关键词在专业名称字典中做包含匹配（等价于原 SQL 的 major_name LIKE '%kw%'，作用在去重名称集合上）。
     * 字典按配置的目录校验间隔（kaoyan.recommend.catalog-check-seconds）刷新；<=0 时每次重新加载。
     */
    private List<String> majorNamesMatching(String keyword) {
        List<String> dict = majorNameDict;
        long ttl = Math.max(0, props.getCatalogCheckSeconds()) * 1000L;
        if (dict.isEmpty() || System.currentTimeMillis() - majorNameDictLoadedAt >= ttl) {
            synchronized (this) {
                if (majorNameDict.isEmpty() || System.currentTimeMillis() - majorNameDictLoadedAt >= ttl) {
                    majorNameDict = List.copyOf(enrollmentMapper.distinctMajorNames());
                    majorNameDictLoadedAt = System.currentTimeMillis();
                }
                dict = majorNameDict;
            }
        }
        List<String> matched = new ArrayList<>();
        for (String name : dict) {
            if (name != null && name.contains(keyword)) {
                matched.add(name);
            }
        }
        return matched;
    }

    private Map<String, Object> pageResult(Page<SchoolInfo> page, List<SchoolListItem> items) {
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
