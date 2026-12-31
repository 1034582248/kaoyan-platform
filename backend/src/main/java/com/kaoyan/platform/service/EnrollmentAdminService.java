package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.entity.AdmissionData;
import com.kaoyan.platform.entity.MajorEnrollment;
import com.kaoyan.platform.entity.SchoolInfo;
import com.kaoyan.platform.mapper.AdmissionDataMapper;
import com.kaoyan.platform.mapper.MajorEnrollmentMapper;
import com.kaoyan.platform.mapper.SchoolInfoMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 考研信息管理（管理端 CRUD）：以"招生年度 + 培养单位 + 专业代码"为唯一口径。
 * 关键词过滤全部在 SQL 侧完成（先解析出院校 ID，再与专业字段做 OR），保证 total 与记录一致。
 */
@Service
@RequiredArgsConstructor
public class EnrollmentAdminService {

    private final MajorEnrollmentMapper enrollmentMapper;
    private final AdmissionDataMapper admissionMapper;
    private final SchoolInfoMapper schoolMapper;
    private final DictLogService logService;

    /** 分页查询：keyword 匹配院校名/专业代码/专业名 */
    public Map<String, Object> page(int pageNo, int pageSize, String keyword, Integer year) {
        LambdaQueryWrapper<MajorEnrollment> qw = new LambdaQueryWrapper<MajorEnrollment>()
                .eq(year != null, MajorEnrollment::getYear, year)
                .orderByDesc(MajorEnrollment::getYear, MajorEnrollment::getId);
        if (keyword != null && !keyword.isBlank()) {
            List<Long> schoolIds = schoolMapper.selectList(new LambdaQueryWrapper<SchoolInfo>()
                            .like(SchoolInfo::getName, keyword))
                    .stream().map(SchoolInfo::getId).toList();
            qw.and(w -> {
                w.like(MajorEnrollment::getMajorCode, keyword)
                        .or().like(MajorEnrollment::getMajorName, keyword);
                if (!schoolIds.isEmpty()) {
                    w.or().in(MajorEnrollment::getSchoolId, schoolIds);
                }
            });
        }

        Page<MajorEnrollment> page = enrollmentMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        List<MajorEnrollment> records = page.getRecords();
        Map<Long, String> schoolNames = records.isEmpty() ? Map.of() : schoolMapper.selectBatchIds(
                        records.stream().map(MajorEnrollment::getSchoolId).distinct().toList())
                .stream().collect(Collectors.toMap(SchoolInfo::getId, SchoolInfo::getName));

        List<Map<String, Object>> items = new ArrayList<>();
        for (MajorEnrollment e : records) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", e.getId());
            item.put("year", e.getYear());
            item.put("schoolId", e.getSchoolId());
            item.put("schoolName", schoolNames.get(e.getSchoolId()));
            item.put("majorCode", e.getMajorCode());
            item.put("majorName", e.getMajorName());
            item.put("initialExam", e.getInitialExam());
            item.put("retestExam", e.getRetestExam());
            item.put("retestNote", e.getRetestNote());
            item.put("planNum", e.getPlanNum());
            item.put("tuition", e.getTuition());
            item.put("dataSource", e.getDataSource());
            items.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", page.getTotal());
        result.put("records", items);
        return result;
    }

    @Transactional
    public MajorEnrollment create(MajorEnrollment form, String operator) {
        validate(form);
        checkUnique(null, form);
        MajorEnrollment e = new MajorEnrollment();
        copy(form, e);
        enrollmentMapper.insert(e);
        logService.log(operator, "考研信息", "新增",
                "新增招生记录：" + e.getYear() + " " + schoolName(e.getSchoolId()) + " " + e.getMajorCode());
        return e;
    }

    @Transactional
    public MajorEnrollment update(Long id, MajorEnrollment form, String operator) {
        MajorEnrollment exist = enrollmentMapper.selectById(id);
        if (exist == null) {
            throw new BizException("招生记录不存在");
        }
        validate(form);
        checkUnique(id, form);
        copy(form, exist);
        enrollmentMapper.updateById(exist);
        logService.log(operator, "考研信息", "修改",
                "修改招生记录 #" + id + "：" + exist.getYear() + " " + schoolName(exist.getSchoolId()) + " " + exist.getMajorCode());
        return exist;
    }

    @Transactional
    public void delete(Long id, String operator) {
        MajorEnrollment exist = enrollmentMapper.selectById(id);
        if (exist == null) {
            throw new BizException("招生记录不存在");
        }
        admissionMapper.delete(new LambdaQueryWrapper<AdmissionData>()
                .eq(AdmissionData::getEnrollmentId, id));
        enrollmentMapper.deleteById(id);
        logService.log(operator, "考研信息", "删除",
                "删除招生记录 #" + id + "：" + exist.getYear() + " " + schoolName(exist.getSchoolId()) + " " + exist.getMajorCode());
    }

    /** 查询某招生专业已录入的历年录取数据（按年度倒序），供管理端弹窗回显 */
    public List<AdmissionData> listAdmission(Long enrollmentId) {
        if (enrollmentId == null) {
            throw new BizException("缺少招生专业 ID");
        }
        if (enrollmentMapper.selectById(enrollmentId) == null) {
            throw new BizException("招生专业不存在");
        }
        return admissionMapper.selectList(new LambdaQueryWrapper<AdmissionData>()
                .eq(AdmissionData::getEnrollmentId, enrollmentId)
                .orderByDesc(AdmissionData::getYear));
    }

    /**
     * 新增/修改历年录取数据（管理员录入）。
     *
     * @param overwrite 已存在同年度数据时是否允许覆盖。
     *                  默认 false：直接拒绝，避免"弹窗里是默认值、点保存就把真实数据覆盖掉"。
     */
    @Transactional
    public void saveAdmission(AdmissionData form, String operator, boolean overwrite) {
        if (form.getEnrollmentId() == null) {
            throw new BizException("缺少招生专业 ID");
        }
        if (form.getYear() == null || form.getYear() < 2000) {
            throw new BizException("年度不合法");
        }
        if (enrollmentMapper.selectById(form.getEnrollmentId()) == null) {
            throw new BizException("招生专业不存在");
        }
        AdmissionData exist = admissionMapper.selectOne(new LambdaQueryWrapper<AdmissionData>()
                .eq(AdmissionData::getEnrollmentId, form.getEnrollmentId())
                .eq(AdmissionData::getYear, form.getYear()));
        if (exist == null) {
            form.setId(null);
            admissionMapper.insert(form);
            logService.log(operator, "考研信息", "录取数据",
                    "新增录取数据：招生专业 #" + form.getEnrollmentId() + "，" + form.getYear() + " 年");
            return;
        }
        if (!overwrite) {
            throw new BizException("该招生专业 " + form.getYear() + " 年录取数据已存在；"
                    + "如确需覆盖请确认覆盖（overwrite=true）");
        }
        form.setId(exist.getId());
        admissionMapper.updateById(form);
        logService.log(operator, "考研信息", "录取数据",
                "覆盖录取数据：招生专业 #" + form.getEnrollmentId() + "，" + form.getYear() + " 年");
    }

    private void copy(MajorEnrollment from, MajorEnrollment to) {
        to.setYear(from.getYear());
        to.setSchoolId(from.getSchoolId());
        to.setMajorCode(from.getMajorCode());
        to.setMajorName(from.getMajorName());
        to.setInitialExam(from.getInitialExam());
        to.setRetestExam(from.getRetestExam());
        to.setRetestNote(from.getRetestNote());
        to.setPlanNum(from.getPlanNum());
        to.setTuition(from.getTuition());
        to.setDataSource(from.getDataSource());
        // 全量化阶段三：门类/学习方式/培养单位随行保存；门类未填时按专业代码前 2 位自动推导
        to.setDwzymc(from.getDwzymc() == null ? "" : from.getDwzymc().trim());
        to.setXxfs(from.getXxfs() == null || from.getXxfs().isBlank() ? "全日制" : from.getXxfs().trim());
        String gate = from.getMldm() == null || from.getMldm().isBlank()
                ? MajorEnrollment.gateOf(from.getMajorCode()) : from.getMldm().trim();
        to.setMldm(gate);
        to.setMlmc(from.getMlmc() != null && !from.getMlmc().isBlank()
                ? from.getMlmc().trim() : MajorEnrollment.gateName(gate));
        to.setYjxkdm(from.getYjxkdm() == null || from.getYjxkdm().isBlank() ? null : from.getYjxkdm().trim());
        to.setYjxkmc(from.getYjxkmc() == null || from.getYjxkmc().isBlank() ? null : from.getYjxkmc().trim());
    }

    private void validate(MajorEnrollment form) {
        if (form.getYear() == null || form.getYear() < 2000) {
            throw new BizException("招生年度不合法");
        }
        if (form.getMajorCode() == null || form.getMajorCode().isBlank()) {
            throw new BizException("专业代码不能为空");
        }
        if (form.getMajorName() == null || form.getMajorName().isBlank()) {
            throw new BizException("专业名称不能为空");
        }
        if (form.getInitialExam() == null || form.getInitialExam().isBlank()) {
            throw new BizException("初试科目不能为空");
        }
        if (form.getSchoolId() == null || schoolMapper.selectById(form.getSchoolId()) == null) {
            throw new BizException("培养单位不存在");
        }
        if (form.getRetestNote() == null || form.getRetestNote().isBlank()) {
            form.setRetestNote("官方未公布");
        }
        if (form.getDataSource() == null || form.getDataSource().isBlank()) {
            form.setDataSource("管理员录入");
        }
    }

    /** 唯一性校验：招生年度 + 培养单位 + 专业代码 */
    private void checkUnique(Long excludeId, MajorEnrollment form) {
        Long count = enrollmentMapper.selectCount(new LambdaQueryWrapper<MajorEnrollment>()
                .eq(MajorEnrollment::getYear, form.getYear())
                .eq(MajorEnrollment::getSchoolId, form.getSchoolId())
                .eq(MajorEnrollment::getMajorCode, form.getMajorCode())
                .ne(excludeId != null, MajorEnrollment::getId, excludeId));
        if (count > 0) {
            throw new BizException("该招生年度下此院校与专业代码的记录已存在（招生年度+培养单位+专业代码需唯一）");
        }
    }

    private String schoolName(Long schoolId) {
        SchoolInfo s = schoolMapper.selectById(schoolId);
        return s == null ? String.valueOf(schoolId) : s.getName();
    }
}
