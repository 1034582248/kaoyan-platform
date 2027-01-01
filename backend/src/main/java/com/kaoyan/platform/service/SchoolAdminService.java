package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.entity.MajorEnrollment;
import com.kaoyan.platform.entity.SchoolInfo;
import com.kaoyan.platform.mapper.MajorEnrollmentMapper;
import com.kaoyan.platform.mapper.SchoolInfoMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 院校信息管理（管理端 CRUD）。存在招生记录的院校不允许删除，避免产生孤儿数据。
 */
@Service
@RequiredArgsConstructor
public class SchoolAdminService {

    private final SchoolInfoMapper schoolMapper;
    private final MajorEnrollmentMapper enrollmentMapper;
    private final DictLogService logService;
    private final CatalogVersionService catalogVersionService;

    public Map<String, Object> page(int pageNo, int pageSize, String keyword) {
        Page<SchoolInfo> page = schoolMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<SchoolInfo>()
                        .and(keyword != null && !keyword.isBlank(), w -> w
                                .like(SchoolInfo::getName, keyword)
                                .or().like(SchoolInfo::getProvince, keyword)
                                .or().like(SchoolInfo::getCity, keyword))
                        .orderByAsc(SchoolInfo::getId));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", page.getTotal());
        result.put("records", page.getRecords());
        return result;
    }

    /** 院校下拉选项（id + name），供招生信息录入使用 */
    public List<Map<String, Object>> options() {
        return schoolMapper.selectList(new LambdaQueryWrapper<SchoolInfo>().orderByAsc(SchoolInfo::getName))
                .stream().map(s -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", s.getId());
                    m.put("name", s.getName());
                    m.put("province", s.getProvince());
                    m.put("level", s.getLevel());
                    return m;
                }).toList();
    }

    @Transactional
    public SchoolInfo create(SchoolInfo form, String operator) {
        validate(form);
        checkNameUnique(null, form.getName());
        form.setId(null);
        if (form.getDataSource() == null || form.getDataSource().isBlank()) {
            form.setDataSource("管理员录入");
        }
        schoolMapper.insert(form);
        logService.log(operator, "院校信息", "新增", "新增院校：" + form.getName());
        catalogVersionService.bump("管理端新增院校 #" + form.getId());
        return form;
    }

    @Transactional
    public SchoolInfo update(Long id, SchoolInfo form, String operator) {
        SchoolInfo exist = schoolMapper.selectById(id);
        if (exist == null) {
            throw new BizException("院校不存在");
        }
        validate(form);
        checkNameUnique(id, form.getName());
        exist.setName(form.getName());
        exist.setProvince(form.getProvince());
        exist.setCity(form.getCity());
        exist.setLevel(form.getLevel());
        exist.setType(form.getType());
        exist.setDisciplineEval(form.getDisciplineEval() != null && !form.getDisciplineEval().isBlank()
                ? form.getDisciplineEval() : null);
        exist.setOfficialSite(normalizeUrl(form.getOfficialSite()));
        exist.setAdmissionSite(normalizeUrl(form.getAdmissionSite()));
        exist.setDescription(form.getDescription());
        if (form.getDataSource() != null && !form.getDataSource().isBlank()) {
            exist.setDataSource(form.getDataSource());
        }
        schoolMapper.updateById(exist);
        logService.log(operator, "院校信息", "修改", "修改院校 #" + id + "：" + exist.getName());
        catalogVersionService.bump("管理端修改院校 #" + id);
        return exist;
    }

    @Transactional
    public void delete(Long id, String operator) {
        SchoolInfo exist = schoolMapper.selectById(id);
        if (exist == null) {
            throw new BizException("院校不存在");
        }
        long count = enrollmentMapper.selectCount(new LambdaQueryWrapper<MajorEnrollment>()
                .eq(MajorEnrollment::getSchoolId, id));
        if (count > 0) {
            throw new BizException("该院校下仍有 " + count + " 条招生记录，请先删除招生记录");
        }
        schoolMapper.deleteById(id);
        logService.log(operator, "院校信息", "删除", "删除院校 #" + id + "：" + exist.getName());
        catalogVersionService.bump("管理端删除院校 #" + id);
    }

    private void validate(SchoolInfo form) {
        if (form.getName() == null || form.getName().isBlank()) {
            throw new BizException("院校名称不能为空");
        }
        if (form.getProvince() == null || form.getProvince().isBlank()) {
            throw new BizException("省份不能为空");
        }
        if (form.getLevel() == null || form.getLevel().isBlank()) {
            throw new BizException("院校层次不能为空");
        }
    }

    /** 链接字段归一：去空白，空串视为 null；必须以 http(s):// 开头 */
    private String normalizeUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String trimmed = url.trim();
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            throw new BizException("链接必须以 http:// 或 https:// 开头：" + trimmed);
        }
        return trimmed;
    }

    private void checkNameUnique(Long excludeId, String name) {
        long count = schoolMapper.selectCount(new LambdaQueryWrapper<SchoolInfo>()
                .eq(SchoolInfo::getName, name)
                .ne(excludeId != null, SchoolInfo::getId, excludeId));
        if (count > 0) {
            throw new BizException("院校名称已存在：" + name);
        }
    }
}
