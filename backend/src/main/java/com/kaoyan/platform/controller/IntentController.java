package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.dto.IntentRequest;
import com.kaoyan.platform.entity.UserIntent;
import com.kaoyan.platform.security.LoginUser;
import com.kaoyan.platform.service.IntentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/intent")
@RequiredArgsConstructor
public class IntentController {

    private final IntentService intentService;

    @GetMapping
    public Result<UserIntent> get(@AuthenticationPrincipal LoginUser user) {
        return Result.ok(intentService.getByUserId(user.getUserId()));
    }

    @PostMapping
    public Result<UserIntent> save(@AuthenticationPrincipal LoginUser user,
                                    @Valid @RequestBody IntentRequest req) {
        UserIntent form = new UserIntent();
        form.setMajorCode(req.majorCode());
        form.setMajorName(req.majorName());
        form.setUndergradSchool(req.undergradSchool());
        form.setPredictScore(req.predictScore());
        form.setTargetRegion(req.targetRegion());
        form.setPreferLevel(req.preferLevel());
        form.setExpectExam(req.expectExam());
        return Result.ok(intentService.save(user.getUserId(), form));
    }
}
