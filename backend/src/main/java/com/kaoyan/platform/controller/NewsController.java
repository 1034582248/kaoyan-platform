package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.entity.NewsInfo;
import com.kaoyan.platform.service.NewsService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/news")
@RequiredArgsConstructor
public class NewsController {

    private final NewsService newsService;

    @GetMapping
    public Result<Map<String, Object>> page(@RequestParam(defaultValue = "1") int pageNo,
                                             @RequestParam(defaultValue = "10") int pageSize,
                                             @RequestParam(required = false) String category) {
        return Result.ok(newsService.page(pageNo, pageSize, category));
    }

    @GetMapping("/{id}")
    public Result<NewsInfo> detail(@PathVariable Long id) {
        return Result.ok(newsService.detail(id));
    }
}
