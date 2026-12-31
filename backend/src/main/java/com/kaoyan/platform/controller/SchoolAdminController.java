package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.entity.SchoolInfo;
import com.kaoyan.platform.security.LoginUser;
import com.kaoyan.platform.service.SchoolAdminService;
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

import java.util.List;
import java.util.Map;

/**
 * 院校信息管理（仅管理员）
 */
@RestController
@RequestMapping("/api/admin/schools")
@RequiredArgsConstructor
public class SchoolAdminController {

    private final SchoolAdminService schoolAdminService;

    @GetMapping
    public Result<Map<String, Object>> page(@RequestParam(defaultValue = "1") int pageNo,
                                            @RequestParam(defaultValue = "10") int pageSize,
                                            @RequestParam(required = false) String keyword) {
        return Result.ok(schoolAdminService.page(Math.max(1, pageNo), Math.min(Math.max(1, pageSize), 50), keyword));
    }

    /** 院校下拉选项（供招生信息录入使用） */
    @GetMapping("/options")
    public Result<List<Map<String, Object>>> options() {
        return Result.ok(schoolAdminService.options());
    }

    @PostMapping
    public Result<SchoolInfo> create(@AuthenticationPrincipal LoginUser user,
                                     @RequestBody SchoolInfo form) {
        return Result.ok(schoolAdminService.create(form, user.getUsername()));
    }

    @PutMapping("/{id}")
    public Result<SchoolInfo> update(@AuthenticationPrincipal LoginUser user,
                                     @PathVariable Long id,
                                     @RequestBody SchoolInfo form) {
        return Result.ok(schoolAdminService.update(id, form, user.getUsername()));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@AuthenticationPrincipal LoginUser user,
                               @PathVariable Long id) {
        schoolAdminService.delete(id, user.getUsername());
        return Result.ok();
    }
}
