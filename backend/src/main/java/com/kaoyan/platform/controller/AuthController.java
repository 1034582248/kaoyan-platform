package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.dto.LoginRequest;
import com.kaoyan.platform.dto.PasswordRequest;
import com.kaoyan.platform.dto.ProfileRequest;
import com.kaoyan.platform.dto.RefreshRequest;
import com.kaoyan.platform.dto.RegisterRequest;
import com.kaoyan.platform.security.LoginUser;
import com.kaoyan.platform.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/register")
    public Result<Map<String, Object>> register(@Valid @RequestBody RegisterRequest req) {
        return Result.ok(authService.register(req.username(), req.password(), req.nickname()));
    }

    @PostMapping("/login")
    public Result<Map<String, Object>> login(@Valid @RequestBody LoginRequest req) {
        return Result.ok(authService.login(req.username(), req.password()));
    }

    @PostMapping("/refresh")
    public Result<Map<String, Object>> refresh(@Valid @RequestBody RefreshRequest req) {
        return Result.ok(authService.refresh(req.refreshToken()));
    }

    @GetMapping("/me")
    public Result<Map<String, Object>> me(@AuthenticationPrincipal LoginUser user) {
        return Result.ok(authService.currentUser(user.getUserId()));
    }

    @PutMapping("/password")
    public Result<Void> changePassword(@AuthenticationPrincipal LoginUser user,
                                       @Valid @RequestBody PasswordRequest req) {
        authService.changePassword(user.getUserId(), req.oldPassword(), req.newPassword());
        return Result.ok();
    }

    @PutMapping("/profile")
    public Result<Map<String, Object>> updateProfile(@AuthenticationPrincipal LoginUser user,
                                                     @Valid @RequestBody ProfileRequest req) {
        return Result.ok(authService.updateProfile(user.getUserId(), req.nickname()));
    }
}
