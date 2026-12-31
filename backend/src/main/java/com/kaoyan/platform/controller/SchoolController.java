package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.dto.SchoolDetailVO;
import com.kaoyan.platform.entity.UserBehavior;
import com.kaoyan.platform.security.LoginUser;
import com.kaoyan.platform.service.BehaviorService;
import com.kaoyan.platform.service.SchoolService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 院校信息展示与筛选（公开）
 */
@RestController
@RequestMapping("/api/schools")
@RequiredArgsConstructor
public class SchoolController {

    private final SchoolService schoolService;
    private final BehaviorService behaviorService;

    @GetMapping
    public Result<Map<String, Object>> page(@RequestParam(defaultValue = "1") int pageNo,
                                             @RequestParam(defaultValue = "10") int pageSize,
                                             @RequestParam(required = false) String keyword,
                                             @RequestParam(required = false) String province,
                                             @RequestParam(required = false) String level,
                                             @RequestParam(required = false) String eval,
                                             @RequestParam(required = false) String majorCode,
                                             @RequestParam(required = false) String initialExam,
                                             @RequestParam(required = false) Integer year,
                                             @AuthenticationPrincipal LoginUser user) {
        Long userId = user == null ? null : user.getUserId();
        return Result.ok(schoolService.page(Math.max(1, pageNo), Math.min(Math.max(1, pageSize), 50), keyword,
                province, level, eval, majorCode, initialExam, year, userId));
    }

    @GetMapping("/{id}")
    public Result<SchoolDetailVO> detail(@PathVariable Long id,
                                         @AuthenticationPrincipal LoginUser user) {
        Long userId = user == null ? null : user.getUserId();
        // 登录用户浏览详情时记录行为（用于协同过滤与浏览历史）
        if (userId != null) {
            behaviorService.record(userId, id, UserBehavior.TYPE_VIEW);
        }
        return Result.ok(schoolService.detail(id, userId));
    }
}
