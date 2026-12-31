package com.kaoyan.platform.dto;

import java.util.List;

/**
 * 推荐结果项（含推荐依据）。
 * degraded=true 表示推荐服务超时/异常，已降级为热门院校榜单。
 * tier 为录取梯度：冲（概率 < 60%）/ 稳（60%~79%）/ 保（≥ 80%）；无复试线数据时为 null。
 * admitProb 为规则启发式录取概率（0~100，null 表示无法估算）；weightedLine 为按年份加权的复试线。
 * enrollTrend 为扩缩招信号：扩招 / 缩招 / 持平，实际录取人数不足 2 年时为 null；
 * enrollGrowth 为实际录取人数变化率（%，正数为扩招，如 10.5 表示 +10.5%），无法计算时为 null。
 */
public record RecommendItem(Long schoolId, String schoolName, String province, String city, String level, String type,
                            String majorCode, String majorName, String initialExam, String retestExam,
                            Integer planNum, Integer avgScoreLine, Double avgRatio,
                            double topsisScore, double cfScore, double score,
                            Integer weightedLine, Integer admitProb, String tier,
                            String enrollTrend, Double enrollGrowth,
                            boolean degraded, List<String> reasons) {
}
