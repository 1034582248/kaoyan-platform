package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.entity.NewsInfo;
import com.kaoyan.platform.mapper.NewsInfoMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 考研资讯管理（管理端 CRUD）
 */
@Service
@RequiredArgsConstructor
public class NewsAdminService {

    private final NewsInfoMapper newsMapper;
    private final DictLogService logService;

    public Map<String, Object> page(int pageNo, int pageSize, String keyword, String category) {
        Page<NewsInfo> page = newsMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<NewsInfo>()
                        .eq(category != null && !category.isBlank(), NewsInfo::getCategory, category)
                        .like(keyword != null && !keyword.isBlank(), NewsInfo::getTitle, keyword)
                        .orderByDesc(NewsInfo::getPublishTime));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", page.getTotal());
        result.put("records", page.getRecords());
        return result;
    }

    @Transactional
    public NewsInfo create(NewsInfo form, String operator) {
        validate(form);
        form.setId(null);
        if (form.getPublishTime() == null) {
            form.setPublishTime(LocalDateTime.now());
        }
        newsMapper.insert(form);
        logService.log(operator, "资讯管理", "新增", "新增资讯：" + form.getTitle());
        return form;
    }

    @Transactional
    public NewsInfo update(Long id, NewsInfo form, String operator) {
        NewsInfo exist = newsMapper.selectById(id);
        if (exist == null) {
            throw new BizException("资讯不存在");
        }
        validate(form);
        exist.setTitle(form.getTitle());
        exist.setCategory(form.getCategory());
        exist.setSource(form.getSource());
        exist.setContent(form.getContent());
        if (form.getPublishTime() != null) {
            exist.setPublishTime(form.getPublishTime());
        }
        newsMapper.updateById(exist);
        logService.log(operator, "资讯管理", "修改", "修改资讯 #" + id + "：" + exist.getTitle());
        return exist;
    }

    @Transactional
    public void delete(Long id, String operator) {
        NewsInfo exist = newsMapper.selectById(id);
        if (exist == null) {
            throw new BizException("资讯不存在");
        }
        newsMapper.deleteById(id);
        logService.log(operator, "资讯管理", "删除", "删除资讯 #" + id + "：" + exist.getTitle());
    }

    private void validate(NewsInfo form) {
        if (form.getTitle() == null || form.getTitle().isBlank()) {
            throw new BizException("资讯标题不能为空");
        }
        if (form.getContent() == null || form.getContent().isBlank()) {
            throw new BizException("资讯内容不能为空");
        }
    }
}
