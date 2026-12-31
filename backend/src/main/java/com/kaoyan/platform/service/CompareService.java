package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.entity.AdmissionData;
import com.kaoyan.platform.entity.MajorEnrollment;
import com.kaoyan.platform.entity.SchoolInfo;
import com.kaoyan.platform.mapper.AdmissionDataMapper;
import com.kaoyan.platform.mapper.MajorEnrollmentMapper;
import com.kaoyan.platform.mapper.SchoolInfoMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 院校对比（2-4 所）
 */
@Service
@RequiredArgsConstructor
public class CompareService {

    private final SchoolInfoMapper schoolMapper;
    private final MajorEnrollmentMapper enrollmentMapper;
    private final AdmissionDataMapper admissionMapper;

    public Map<String, Object> compare(List<Long> schoolIds) {
        if (schoolIds == null || schoolIds.size() < 2 || schoolIds.size() > 4) {
            throw new BizException("请选择 2-4 所院校进行对比");
        }
        List<SchoolInfo> schools = schoolMapper.selectBatchIds(schoolIds);
        if (schools.size() != schoolIds.size()) {
            throw new BizException("存在无效院校，请刷新后重试");
        }
        Map<Long, MajorEnrollment> latestEnrollment = new HashMap<>();
        for (SchoolInfo s : schools) {
            List<MajorEnrollment> es = enrollmentMapper.selectList(new LambdaQueryWrapper<MajorEnrollment>()
                    .eq(MajorEnrollment::getSchoolId, s.getId())
                    .orderByDesc(MajorEnrollment::getYear, MajorEnrollment::getMajorCode));
            latestEnrollment.put(s.getId(), es.isEmpty() ? null : es.get(0));
        }
        Map<Long, List<AdmissionData>> ads = admissionMapper.selectList(null).stream()
                .collect(Collectors.groupingBy(AdmissionData::getEnrollmentId));

        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row("院校名称", schools, s -> s.getName()));
        rows.add(row("所在地", schools, s -> s.getProvince() + " " + s.getCity()));
        rows.add(row("院校层次", schools, s -> s.getLevel() + (s.getType() == null ? "" : " · " + s.getType())));
        rows.add(row("招生专业（最新年度）", schools, s -> {
            MajorEnrollment e = latestEnrollment.get(s.getId());
            return e == null ? "—" : e.getYear() + " " + e.getMajorCode() + " " + e.getMajorName();
        }));
        rows.add(row("初试科目", schools, s -> {
            MajorEnrollment e = latestEnrollment.get(s.getId());
            return e == null ? "—" : e.getInitialExam();
        }));
        rows.add(row("复试科目", schools, s -> {
            MajorEnrollment e = latestEnrollment.get(s.getId());
            return e == null ? "—" : e.getRetestExam() + "（" + e.getRetestNote() + "）";
        }));
        rows.add(row("拟招生人数", schools, s -> {
            MajorEnrollment e = latestEnrollment.get(s.getId());
            return e == null || e.getPlanNum() == null ? "—" : e.getPlanNum() + " 人";
        }));
        rows.add(row("近三年复试线", schools, s -> {
            MajorEnrollment e = latestEnrollment.get(s.getId());
            if (e == null) {
                return "—";
            }
            List<AdmissionData> list = ads.getOrDefault(e.getId(), List.of());
            return list.isEmpty() ? "—" : list.stream().sorted(Comparator.comparing(AdmissionData::getYear))
                    .map(a -> a.getYear() + ":" + a.getScoreLine()).collect(Collectors.joining("、"));
        }));
        rows.add(row("近三年平均报录比", schools, s -> {
            MajorEnrollment e = latestEnrollment.get(s.getId());
            if (e == null) {
                return "—";
            }
            double avg = ads.getOrDefault(e.getId(), List.of()).stream()
                    .filter(a -> a.getApplyNum() != null && a.getApplyNum() > 0 && a.getActualNum() != null)
                    .mapToDouble(a -> (double) a.getApplyNum() / a.getActualNum()).average().orElse(0);
            return avg <= 0 ? "—" : String.format("%.1f:1", avg);
        }));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schools", schools);
        result.put("rows", rows);
        return result;
    }

    private Map<String, Object> row(String label, List<SchoolInfo> schools,
                                    java.util.function.Function<SchoolInfo, String> valueFn) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("label", label);
        Map<String, Object> values = new LinkedHashMap<>();
        for (SchoolInfo s : schools) {
            values.put(String.valueOf(s.getId()), valueFn.apply(s));
        }
        r.put("values", values);
        return r;
    }
}
