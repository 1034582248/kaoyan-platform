package com.kaoyan.platform.dto;

/**
 * 院校列表项（含命中专业的最新招生摘要）。
 * latestScoreLine 为最新年度复试线（口径与详情页一致），avgRatio 为近 N 年平均报录比。
 * majorCount 为当前筛选条件下该校命中的相关专业数（按专业代码去重计数）。
 */
public record SchoolListItem(Long id, String name, String province, String city, String level, String type,
                             String disciplineEval,
                             Integer enrollYear, String majorCode, String majorName,
                             String initialExam, String retestExam,
                             Integer planNum, Integer latestScoreLine, Integer latestScoreYear,
                             Double avgRatio, Boolean favorited, Integer majorCount) {
}
