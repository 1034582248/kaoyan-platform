package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kaoyan.platform.entity.SchoolInfo;
import com.kaoyan.platform.entity.UserBehavior;
import com.kaoyan.platform.entity.UserIntent;
import com.kaoyan.platform.mapper.SchoolInfoMapper;
import com.kaoyan.platform.mapper.UserBehaviorMapper;
import com.kaoyan.platform.mapper.UserIntentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 推荐算法离线评测：留一法（Leave-One-Out）交叉验证。
 * 对每个拥有 ≥2 条收藏行为的用户，逐一隐藏一条收藏作为真值，
 * 用剩余行为重新生成推荐，计算 Precision@K、Recall@K、NDCG@K、覆盖率与多样性。
 * 支持消融实验（关闭协同过滤 / 关闭熵权法）。
 */
@Service
@RequiredArgsConstructor
public class RecommendEvaluator {

    private final RecommendService recommendService;
    private final UserBehaviorMapper behaviorMapper;
    private final UserIntentMapper intentMapper;
    private final SchoolInfoMapper schoolMapper;

    public Map<String, Object> evaluate(int k, boolean useCf, boolean useEntropy) {
        int topK = Math.max(1, Math.min(k, 20));
        List<UserBehavior> favs = behaviorMapper.selectList(new LambdaQueryWrapper<UserBehavior>()
                .eq(UserBehavior::getBehaviorType, UserBehavior.TYPE_FAVORITE));
        Map<Long, Set<Long>> byUser = new HashMap<>();
        for (UserBehavior b : favs) {
            byUser.computeIfAbsent(b.getUserId(), x -> new HashSet<>()).add(b.getSchoolId());
        }
        Map<Long, SchoolInfo> schoolMap = schoolMapper.selectList(null).stream()
                .collect(Collectors.toMap(SchoolInfo::getId, s -> s));

        int samples = 0;
        double sumPrecision = 0;
        double sumRecall = 0;
        double sumNdcg = 0;
        double sumDiversity = 0;
        Set<Long> recommended = new HashSet<>();
        int evaluatedUsers = 0;

        for (Map.Entry<Long, Set<Long>> entry : byUser.entrySet()) {
            Set<Long> userFavs = entry.getValue();
            if (userFavs.size() < 2) {
                continue;
            }
            evaluatedUsers++;
            UserIntent intent = intentMapper.selectOne(
                    new LambdaQueryWrapper<UserIntent>().eq(UserIntent::getUserId, entry.getKey()));
            for (Long heldOut : userFavs) {
                Set<Long> remaining = new HashSet<>(userFavs);
                remaining.remove(heldOut);
                List<RecommendService.Scored> scored;
                try {
                    scored = recommendService.rank(intent, remaining, useCf, useEntropy);
                } catch (Exception e) {
                    continue;
                }
                List<Long> top = scored.stream().limit(topK)
                        .map(s -> s.school().getId()).toList();
                if (top.isEmpty()) {
                    continue;
                }
                samples++;
                recommended.addAll(top);
                int rank = top.indexOf(heldOut);
                boolean hit = rank >= 0;
                sumPrecision += hit ? 1.0 / top.size() : 0;
                sumRecall += hit ? 1.0 : 0; // 真值集合大小为 1
                sumNdcg += hit ? 1.0 / (Math.log(rank + 2) / Math.log(2)) : 0;
                sumDiversity += diversity(top, schoolMap);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("k", topK);
        result.put("useCf", useCf);
        result.put("useEntropy", useEntropy);
        result.put("evaluatedUsers", evaluatedUsers);
        result.put("samples", samples);
        result.put("precisionAtK", samples == 0 ? 0 : round4(sumPrecision / samples));
        result.put("recallAtK", samples == 0 ? 0 : round4(sumRecall / samples));
        result.put("ndcgAtK", samples == 0 ? 0 : round4(sumNdcg / samples));
        result.put("coverage", schoolMap.isEmpty() ? 0 : round4(recommended.size() * 1.0 / schoolMap.size()));
        result.put("diversity", samples == 0 ? 0 : round4(sumDiversity / samples));
        result.put("totalSchools", schoolMap.size());
        return result;
    }

    /** 消融实验：完整模型 vs 去掉协同过滤 vs 去掉熵权法 vs 两者都去掉 */
    public Map<String, Object> ablation(int k) {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(named("完整模型（AHP+熵权+TOPSIS+ItemCF）", evaluate(k, true, true)));
        rows.add(named("去掉协同过滤", evaluate(k, false, true)));
        rows.add(named("去掉熵权法（纯 AHP）", evaluate(k, true, false)));
        rows.add(named("去掉协同过滤与熵权法", evaluate(k, false, false)));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("k", Math.max(1, Math.min(k, 20)));
        result.put("rows", rows);
        return result;
    }

    private Map<String, Object> named(String name, Map<String, Object> metrics) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("model", name);
        row.putAll(metrics);
        return row;
    }

    /** 多样性：推荐列表内两两院校的（地区、层次）差异度均值 */
    private double diversity(List<Long> top, Map<Long, SchoolInfo> schoolMap) {
        if (top.size() < 2) {
            return 0;
        }
        double sum = 0;
        int pairs = 0;
        for (int i = 0; i < top.size(); i++) {
            for (int j = i + 1; j < top.size(); j++) {
                SchoolInfo a = schoolMap.get(top.get(i));
                SchoolInfo b = schoolMap.get(top.get(j));
                if (a == null || b == null) {
                    continue;
                }
                double d = 0;
                if (!a.getProvince().equals(b.getProvince())) {
                    d += 0.5;
                }
                if (!a.getLevel().equals(b.getLevel())) {
                    d += 0.5;
                }
                sum += d;
                pairs++;
            }
        }
        return pairs == 0 ? 0 : sum / pairs;
    }

    private double round4(double v) {
        return Math.round(v * 10000) / 10000.0;
    }
}
