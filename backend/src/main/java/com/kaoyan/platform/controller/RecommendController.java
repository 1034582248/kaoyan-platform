package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.dto.RecommendItem;
import com.kaoyan.platform.security.LoginUser;
import com.kaoyan.platform.service.RecommendService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/recommend")
@RequiredArgsConstructor
public class RecommendController {

    private final RecommendService recommendService;

    @PostMapping
    public Result<List<RecommendItem>> recommend(@AuthenticationPrincipal LoginUser user) {
        return Result.ok(recommendService.recommend(user.getUserId()));
    }

    /** 推荐历史（含当时的推荐依据） */
    @GetMapping("/history")
    public Result<List<Map<String, Object>>> history(@AuthenticationPrincipal LoginUser user,
                                                     @RequestParam(defaultValue = "50") int limit) {
        return Result.ok(recommendService.history(user.getUserId(), limit));
    }
}
