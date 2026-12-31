package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.entity.SysDict;
import com.kaoyan.platform.service.DictLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/dicts")
@RequiredArgsConstructor
public class DictController {

    private final DictLogService dictLogService;

    @GetMapping("/{type}")
    public Result<List<SysDict>> list(@PathVariable String type) {
        return Result.ok(dictLogService.listByType(type));
    }
}
