package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.service.RecommendEvaluator;
import com.kaoyan.platform.service.RecommendService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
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

    /** 推荐分桶缓存运行指标（桶数/条目数/估算字节/命中/未命中/淘汰/清理/当前目录版本） */
    @GetMapping("/cache-stats")
    public Result<Map<String, Object>> cacheStats() {
        return Result.ok(recommendService.cacheStats());
    }

    /** 手动清空推荐分桶缓存（运维排障 / 压测复现用）：清空全部桶并递增世代号，累计统计计数保留 */
    @PostMapping("/cache-clear")
    public Result<Map<String, Object>> cacheClear() {
        recommendService.clearCache();
        return Result.ok(recommendService.cacheStats());
    }
}
