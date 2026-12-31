package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.entity.NewsInfo;
import com.kaoyan.platform.mapper.NewsInfoMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 考研资讯
 */
@Service
@RequiredArgsConstructor
public class NewsService {

    private final NewsInfoMapper newsMapper;

    public Map<String, Object> page(int pageNo, int pageSize, String category) {
        Page<NewsInfo> page = newsMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<NewsInfo>()
                        .eq(category != null && !category.isBlank(), NewsInfo::getCategory, category)
                        .orderByDesc(NewsInfo::getPublishTime));
        return Map.of("total", page.getTotal(), "records", page.getRecords());
    }

    public NewsInfo detail(Long id) {
        NewsInfo news = newsMapper.selectById(id);
        if (news == null) {
            throw new BizException("资讯不存在");
        }
        return news;
    }
}
