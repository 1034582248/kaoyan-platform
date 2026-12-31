package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.security.LoginUser;
import com.kaoyan.platform.service.UserAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 用户管理（仅管理员）
 */
@RestController
@RequestMapping("/api/admin/users")
@RequiredArgsConstructor
public class UserAdminController {

    private final UserAdminService userAdminService;

    @GetMapping
    public Result<Map<String, Object>> page(@RequestParam(defaultValue = "1") int pageNo,
                                            @RequestParam(defaultValue = "10") int pageSize,
                                            @RequestParam(required = false) String keyword) {
        return Result.ok(userAdminService.page(Math.max(1, pageNo), Math.min(Math.max(1, pageSize), 50), keyword));
    }

    @PutMapping("/{id}/role")
    public Result<Void> updateRole(@AuthenticationPrincipal LoginUser user,
                                   @PathVariable Long id,
                                   @RequestBody RoleRequest req) {
        userAdminService.updateRole(id, req.role(), user.getUsername());
        return Result.ok();
    }

    @PutMapping("/{id}/password")
    public Result<Void> resetPassword(@AuthenticationPrincipal LoginUser user,
                                      @PathVariable Long id,
                                      @RequestBody ResetPasswordRequest req) {
        userAdminService.resetPassword(id, req.newPassword(), user.getUsername());
        return Result.ok();
    }

    public record RoleRequest(String role) {
    }

    public record ResetPasswordRequest(String newPassword) {
    }
}
