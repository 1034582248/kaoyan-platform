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
 * 考研信息管理（管理端 CRUD）：以「招生年度 + 院校 + 专业代码 + 培养单位（院系）+ 学习方式」五元组为唯一口径
 * （与 {@code uk_enrollment} 唯一键一致，审查 P1-2）；门类必须与专业代码前 2 位一致（审查 P3-4）。
 * 关键词过滤全部在 SQL 侧完成（先解析出院校 ID，再与专业字段做 OR），保证 total 与记录一致。
 * 招生/录取数据的增删改完成后递增统一目录版本号（{@link CatalogVersionService#bump(String)}，审查 P2-16），
 * 使专业字典快照与推荐缓存即时失效。
 */
@Service
@RequiredArgsConstructor
public class EnrollmentAdminService {

    private final MajorEnrollmentMapper enrollmentMapper;
    private final AdmissionDataMapper admissionMapper;
    private final SchoolInfoMapper schoolMapper;
    private final DictLogService logService;
    private final CatalogVersionService catalogVersionService;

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
            item.put("dwzymc", e.getDwzymc());
            item.put("xxfs", e.getXxfs());
            item.put("mldm", e.getMldm());
            item.put("mlmc", e.getMlmc());
            item.put("yjxkdm", e.getYjxkdm());
            item.put("yjxkmc", e.getYjxkmc());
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
        catalogVersionService.bump("管理端新增招生记录 #" + e.getId());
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
        catalogVersionService.bump("管理端修改招生记录 #" + id);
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
        catalogVersionService.bump("管理端删除招生记录 #" + id);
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
            catalogVersionService.bump("管理端新增录取数据：招生专业 #" + form.getEnrollmentId());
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
        catalogVersionService.bump("管理端覆盖录取数据：招生专业 #" + form.getEnrollmentId());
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
        // 全量化阶段三：门类/学习方式/培养单位随行保存；门类由专业代码前 2 位推导（validate 已保证一致）
        to.setDwzymc(from.getDwzymc() == null ? "" : from.getDwzymc().trim());
        to.setXxfs(from.getXxfs() == null || from.getXxfs().isBlank() ? "全日制" : from.getXxfs().trim());
        String gate = MajorEnrollment.gateOf(from.getMajorCode().trim());
        to.setMldm(gate);
        to.setMlmc(MajorEnrollment.gateName(gate));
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
        form.setMajorCode(form.getMajorCode().trim());
        // 审查 P3-4：门类必须与专业代码前 2 位一致，不再接受手工填写的不一致门类
        String gate = MajorEnrollment.gateOf(form.getMajorCode());
        if (gate == null) {
            throw new BizException("专业代码格式不正确：应为以标准学科门类代码（01~14）开头的数字代码，如 081200");
        }
        if (form.getMldm() != null && !form.getMldm().isBlank() && !gate.equals(form.getMldm().trim())) {
            throw new BizException("门类与专业代码不一致：专业代码 " + form.getMajorCode() + " 对应门类为 "
                    + gate + " " + MajorEnrollment.gateName(gate) + "，请留空由系统自动推导或修正门类");
        }
        if (form.getXxfs() != null && !form.getXxfs().isBlank()) {
            String xf = form.getXxfs().trim();
            if (!"全日制".equals(xf) && !"非全日制".equals(xf)) {
                throw new BizException("学习方式仅支持「全日制」或「非全日制」");
            }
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

    /**
     * 统一唯一性校验（审查 P1-2）：招生年度 + 院校 + 专业代码 + 培养单位（院系）+ 学习方式 五元组，
     * 与数据库唯一键 {@code uk_enrollment} 口径一致。培养单位空值归一为 ""、学习方式空值归一为「全日制」
     * （与实体 {@link MajorEnrollment#uniqueKey()} 一致）。管理端新增/修改与 Excel 导入共用本方法。
     *
     * @param excludeId 修改时排除自身记录 ID，新增时传 null
     * @return 已存在的同键记录数
     */
    public long countSameKey(Long excludeId, Integer year, Long schoolId, String majorCode,
                             String dwzymc, String xxfs) {
        String dw = dwzymc == null ? "" : dwzymc.trim();
        String xf = normalizeXxfs(xxfs);
        return enrollmentMapper.selectCount(new LambdaQueryWrapper<MajorEnrollment>()
                .eq(MajorEnrollment::getYear, year)
                .eq(MajorEnrollment::getSchoolId, schoolId)
                .eq(MajorEnrollment::getMajorCode, majorCode == null ? null : majorCode.trim())
                .eq(MajorEnrollment::getDwzymc, dw)
                .eq(MajorEnrollment::getXxfs, xf)
                .ne(excludeId != null, MajorEnrollment::getId, excludeId));
    }

    /** 学习方式归一：空值视为「全日制」（与唯一键/实体 uniqueKey 口径一致） */
    public static String normalizeXxfs(String xxfs) {
        return xxfs == null || xxfs.isBlank() ? "全日制" : xxfs.trim();
    }

    /** 唯一键的人类可读描述（用于冲突提示） */
    public static String uniqueKeyText(Integer year, String schoolName, String majorCode, String dwzymc, String xxfs) {
        String dw = dwzymc == null || dwzymc.isBlank() ? "（未填培养单位）" : dwzymc.trim();
        return year + " 年 · " + schoolName + " · " + dw + " · " + normalizeXxfs(xxfs) + " · " + majorCode;
    }

    /** 唯一性校验：五元组重复时给出可读原因 */
    private void checkUnique(Long excludeId, MajorEnrollment form) {
        long count = countSameKey(excludeId, form.getYear(), form.getSchoolId(), form.getMajorCode(),
                form.getDwzymc(), form.getXxfs());
        if (count > 0) {
            throw new BizException("记录已存在：" + uniqueKeyText(form.getYear(), schoolName(form.getSchoolId()),
                    form.getMajorCode().trim(), form.getDwzymc(), form.getXxfs())
                    + "（招生年度+院校+专业代码+培养单位+学习方式 需唯一）");
        }
    }

    private String schoolName(Long schoolId) {
        SchoolInfo s = schoolMapper.selectById(schoolId);
        return s == null ? String.valueOf(schoolId) : s.getName();
    }
}
