package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.dto.MajorOption;
import com.kaoyan.platform.entity.SysDict;
import com.kaoyan.platform.service.DictLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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

    /**
     * 专业选项搜索：按专业代码/名称模糊匹配 + 门类过滤，SQL 侧去重与 LIMIT。
     * 供意向页/列表页「专业」选择器使用（全量目录下不能把全部专业行返回前端）。
     */
    @GetMapping("/major-options")
    public Result<List<MajorOption>> majorOptions(@RequestParam(required = false) String keyword,
                                                  @RequestParam(required = false) String mldm,
                                                  @RequestParam(defaultValue = "50") int limit) {
        return Result.ok(dictLogService.majorOptions(keyword, mldm, limit));
    }
}
