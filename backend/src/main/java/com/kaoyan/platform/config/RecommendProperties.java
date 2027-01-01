package com.kaoyan.platform.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 推荐算法可调参数（集中在配置中，避免算法细节散落为魔法数）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "kaoyan.recommend")
public class RecommendProperties {

    /** 返回推荐条数 */
    private int topN = 10;

    /** 主观(AHP)权重占比 α，客观(熵权)占比 1-α */
    private double ahpAlpha = 0.6;

    /** 协同过滤融合系数 β */
    private double cfBeta = 0.2;

    /** 分数匹配容差：预估分与复试线相差多少分时匹配度降为 0 */
    private double scoreTolerance = 120;

    /** 院校层次每差一档的匹配度衰减 */
    private double levelStep = 0.25;

    /** 统计窗口（近 N 年），用于分数线与报录比均值 */
    private int recentYears = 3;

    /** 推荐计算超时时间，超时降级为热门院校榜单 */
    private long timeoutMs = 1500;

    /** 推荐结果缓存秒数 */
    private long cacheSeconds = 300;

    /** 缓存分桶的分数段（分）：如 10 表示 320 与 327 落入同一分数段桶（桶内仍按精确分值命中） */
    private int cacheScoreBand = 10;

    /** 单个分桶内最多缓存的条目数（超出先清过期、再淘汰最早到期的条目） */
    private int cacheMaxPerBucket = 200;

    /** 分桶总数上限（超出先清空桶、再淘汰最久未访问的桶） */
    private int cacheMaxBuckets = 200;

    /**
     * 目录年度（MAX(year)）校验间隔秒数：<=0 表示每次推荐都校验；变化时清空全部分桶。
     * 同时用作招生目录字典（专业名称字典 / 专业选项快照）的目录版本校验间隔：版本 =（最新年度, 招生表最大主键），
     * 变化时重建字典快照；<=0 表示每次请求重建（测试用）。
     */
    private long catalogCheckSeconds = 60;

    /** 每用户保留的推荐记录条数（超出部分清理） */
    private int recordKeep = 200;

    /** 推荐计算线程数；<=0 时按 CPU 核数自动推导（max(2, 核数/2)） */
    private int calcThreads = 0;

    /**
     * 推荐计算排队上限。队列满时新请求直接降级为热门榜单（AbortPolicy），
     * 避免慢查询把请求堆在无界队列里，导致全站推荐长期降级。
     */
    private int calcQueueSize = 32;

    /**
     * 召回阶段候选专业行上限（SQL 侧 LIMIT）：全量目录（约 14 万专业行）下避免全表加载，
     * 召回按「最新年度优先 + 同校同专业去重」在 SQL 层完成后再截断。
     */
    private int recallLimit = 500;

    /** ItemCF 行为扫描时间窗口（天）：只统计近期收藏行为；<=0 表示不限时间 */
    private int cfWindowDays = 180;

    /** ItemCF 行为扫描条数上限（按时间倒序截取，避免全表加载用户行为） */
    private int cfScanLimit = 20000;
}
