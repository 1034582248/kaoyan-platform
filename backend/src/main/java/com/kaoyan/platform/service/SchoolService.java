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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 院校信息展示与筛选。
 * 分页与过滤全部下推到 SQL：先按招生条件筛出院校 ID，再对 school_info 分页，
 * 最后只加载当前页院校的招生记录、录取数据与收藏状态（避免全表扫描与 N+1 查询）。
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
            List<Long> schoolIds = enrollmentMapper.selectList(
                            enrollmentFilter(majorCode, initialExam, year, mldm, xxfs, majorName))
                    .stream().map(MajorEnrollment::getSchoolId).distinct().toList();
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

        // 只加载当前页院校的招生记录（沿用同一套招生条件，保证展示的一定是命中的专业）
        List<Long> pageSchoolIds = schools.stream().map(SchoolInfo::getId).toList();
        List<MajorEnrollment> enrollments = enrollmentMapper.selectList(
                enrollmentFilter(majorCode, initialExam, year, mldm, xxfs, majorName)
                        .in(MajorEnrollment::getSchoolId, pageSchoolIds));
        Map<Long, MajorEnrollment> picked = pickEnrollment(enrollments, majorCode);
        Map<Long, Set<String>> majorCodesBySchool = enrollments.stream()
                .collect(Collectors.groupingBy(MajorEnrollment::getSchoolId,
                        Collectors.mapping(MajorEnrollment::getMajorCode, Collectors.toSet())));

        List<Long> enrollmentIds = picked.values().stream().map(MajorEnrollment::getId).toList();
        Map<Long, List<AdmissionData>> admissionMap = loadAdmissions(enrollmentIds);
        Set<Long> favIds = behaviorService.favoriteSchoolIds(userId, pageSchoolIds);

        List<SchoolListItem> items = new ArrayList<>();
        for (SchoolInfo s : schools) {
            MajorEnrollment e = picked.get(s.getId());
            int majorCount = majorCodesBySchool.getOrDefault(s.getId(), Set.of()).size();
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

    /** 招生条件（SQL 侧过滤）：专业代码前缀 / 初试科目 / 年度 / 门类 / 学习方式 / 专业名称模糊 */
    private LambdaQueryWrapper<MajorEnrollment> enrollmentFilter(String majorCode, String initialExam, Integer year,
                                                                 String mldm, String xxfs, String majorName) {
        return new LambdaQueryWrapper<MajorEnrollment>()
                .likeRight(notBlank(majorCode), MajorEnrollment::getMajorCode, majorCode)
                .like(notBlank(initialExam), MajorEnrollment::getInitialExam, initialExam)
                .eq(year != null, MajorEnrollment::getYear, year)
                .eq(notBlank(mldm), MajorEnrollment::getMldm, mldm)
                .eq(notBlank(xxfs), MajorEnrollment::getXxfs, xxfs)
                .like(notBlank(majorName), MajorEnrollment::getMajorName, majorName);
    }

    /**
     * 每所院校选一条展示用的招生记录：
     * 优先"专业代码完全命中筛选条件"的记录，其次按年度倒序、专业代码升序。
     */
    private Map<Long, MajorEnrollment> pickEnrollment(List<MajorEnrollment> enrollments, String majorCode) {
        Map<Long, MajorEnrollment> picked = new HashMap<>();
        for (MajorEnrollment e : enrollments) {
            MajorEnrollment exist = picked.get(e.getSchoolId());
            if (exist == null || better(e, exist, majorCode)) {
                picked.put(e.getSchoolId(), e);
            }
        }
        return picked;
    }

    private boolean better(MajorEnrollment candidate, MajorEnrollment current, String majorCode) {
        boolean candExact = notBlank(majorCode) && majorCode.equals(candidate.getMajorCode());
        boolean currExact = notBlank(majorCode) && majorCode.equals(current.getMajorCode());
        if (candExact != currExact) {
            return candExact;
        }
        if (!candidate.getYear().equals(current.getYear())) {
            return candidate.getYear() > current.getYear();
        }
        return candidate.getMajorCode().compareTo(current.getMajorCode()) < 0;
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
