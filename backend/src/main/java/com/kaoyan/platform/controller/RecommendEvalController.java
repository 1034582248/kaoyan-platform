package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.service.RecommendEvaluator;
import com.kaoyan.platform.service.RecommendService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 推荐算法离线评测与消融实验（仅管理员）
 */
@RestController
@RequestMapping("/api/admin/recommend")
@RequiredArgsConstructor
public class RecommendEvalController {

    private final RecommendEvaluator evaluator;
    private final RecommendService recommendService;

    @GetMapping("/eval")
    public Result<Map<String, Object>> evaluate(@RequestParam(defaultValue = "5") int k,
                                                @RequestParam(defaultValue = "true") boolean useCf,
                                                @RequestParam(defaultValue = "true") boolean useEntropy) {
        return Result.ok(evaluator.evaluate(k, useCf, useEntropy));
    }

    @GetMapping("/ablation")
    public Result<Map<String, Object>> ablation(@RequestParam(defaultValue = "5") int k) {
        return Result.ok(evaluator.ablation(k));
    }

    /** 推荐分桶缓存运行指标（桶数/条目数/命中/未命中/淘汰/当前目录年度） */
    @GetMapping("/cache-stats")
    public Result<Map<String, Object>> cacheStats() {
        return Result.ok(recommendService.cacheStats());
    }
}
