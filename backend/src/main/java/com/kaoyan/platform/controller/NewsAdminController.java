package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.entity.NewsInfo;
import com.kaoyan.platform.security.LoginUser;
import com.kaoyan.platform.service.NewsAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 资讯管理（仅管理员）
 */
@RestController
@RequestMapping("/api/admin/news")
@RequiredArgsConstructor
public class NewsAdminController {

    private final NewsAdminService newsAdminService;

    @GetMapping
    public Result<Map<String, Object>> page(@RequestParam(defaultValue = "1") int pageNo,
                                            @RequestParam(defaultValue = "10") int pageSize,
                                            @RequestParam(required = false) String keyword,
                                            @RequestParam(required = false) String category) {
        return Result.ok(newsAdminService.page(Math.max(1, pageNo), Math.min(Math.max(1, pageSize), 50),
                keyword, category));
    }

    @PostMapping
    public Result<NewsInfo> create(@AuthenticationPrincipal LoginUser user,
                                   @RequestBody NewsInfo form) {
        return Result.ok(newsAdminService.create(form, user.getUsername()));
    }

    @PutMapping("/{id}")
    public Result<NewsInfo> update(@AuthenticationPrincipal LoginUser user,
                                   @PathVariable Long id,
                                   @RequestBody NewsInfo form) {
        return Result.ok(newsAdminService.update(id, form, user.getUsername()));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@AuthenticationPrincipal LoginUser user,
                               @PathVariable Long id) {
        newsAdminService.delete(id, user.getUsername());
        return Result.ok();
    }
}
