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

    /**
     * @param score 预估总分覆盖参数（可选）：传入时用该分数替代报考意向中的预估分做即时试算，
     *              不落库、不写推荐历史。供推荐页顶部「按此分数重新计算」使用。
     */
    @PostMapping
    public Result<List<RecommendItem>> recommend(@AuthenticationPrincipal LoginUser user,
                                                  @RequestParam(required = false) Integer score) {
        return Result.ok(recommendService.recommend(user.getUserId(), score));
    }

    /** 推荐历史（含当时的推荐依据） */
    @GetMapping("/history")
    public Result<List<Map<String, Object>>> history(@AuthenticationPrincipal LoginUser user,
                                                     @RequestParam(defaultValue = "50") int limit) {
        return Result.ok(recommendService.history(user.getUserId(), limit));
    }
}
