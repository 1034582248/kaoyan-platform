package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.security.LoginUser;
import com.kaoyan.platform.service.BehaviorService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/behavior")
@RequiredArgsConstructor
public class BehaviorController {

    private final BehaviorService behaviorService;

    /** 收藏 / 取消收藏（toggle） */
    @PostMapping("/favorite/{schoolId}")
    public Result<Map<String, Object>> toggleFavorite(@AuthenticationPrincipal LoginUser user,
                                                       @PathVariable Long schoolId) {
        boolean favorited = behaviorService.toggleFavorite(user.getUserId(), schoolId);
        return Result.ok(Map.of("favorited", favorited));
    }

    @GetMapping("/favorites")
    public Result<List<Map<String, Object>>> favorites(@AuthenticationPrincipal LoginUser user) {
        return Result.ok(behaviorService.favorites(user.getUserId()));
    }

    @GetMapping("/history")
    public Result<List<Map<String, Object>>> history(@AuthenticationPrincipal LoginUser user,
                                                     @RequestParam(defaultValue = "50") int limit) {
        return Result.ok(behaviorService.history(user.getUserId(), limit));
    }
}
