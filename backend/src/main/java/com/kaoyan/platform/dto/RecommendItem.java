package com.kaoyan.platform.dto;

import java.util.List;

/**
 * 推荐结果项（含推荐依据）。
 * degraded=true 表示推荐服务超时/异常，已降级为热门院校榜单。
 */
public record RecommendItem(Long schoolId, String schoolName, String province, String city, String level, String type,
                            String majorCode, String majorName, String initialExam, String retestExam,
                            Integer planNum, Integer avgScoreLine, Double avgRatio,
                            double topsisScore, double cfScore, double score,
                            boolean degraded, List<String> reasons) {
}
