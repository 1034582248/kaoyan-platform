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
     * 缓存条目估算总字节上限（审查 P2-15）：缓存按「字符长度估算」的条目权重累计，超出后按最早到期淘汰。
     * 默认 64MB，避免 200×200 条上限在高活跃下把堆撑到数百 MB。
     */
    private long cacheMaxBytes = 64L * 1024 * 1024;

    /**
     * 列表「专业名称」模糊搜索允许命中的去重专业名上限（审查 P2-6）：命中名称过多时 IN 列表会参数爆炸
     * 且查询退化到秒级，超出直接提示用户补充更精确的关键词（前端同时限制至少 2 个字符）。
     */
    private int majorNameMaxNames = 200;

    /** 列表「初试科目」包含筛选允许命中的去重科目文本上限（字典过滤后走 IN 回表） */
    private int initialExamMaxNames = 50;

    /** 详情接口默认最多返回的专业行数（按年度筛选后仍超出时截断，避免单校全量目录拖慢首屏） */
    private int detailMaxEnrollments = 300;

    /** 择校报告第三节「历年录取数据」最多输出的专业子表数（审查 P3-1，其余在文中注明省略数量） */
    private int reportAdmissionLimit = 15;

    /** 择校报告第四节「报考建议」最多输出的行数（审查 P3-1） */
    private int reportAdviceLimit = 15;

    /**
     * 统一目录版本校验间隔秒数（审查 P2-7）：<=0 表示每次校验。
     * 版本由 {@code CatalogVersionService} 统一维护 = 显式版本号（catalog_version.epoch，管理端增删改/导入后 bump 即时生效）
     * + 数据库派生兜底（MAX(year)、招生表 MAX(id)、录取表 MAX(id)）。专业字典快照与推荐缓存共用该版本，
     * 版本变化时推荐缓存整体清空、字典快照重建。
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
     * 召回阶段候选上限（SQL 侧 LIMIT）：新召回按「每校最匹配一行」组织（候选上界 = 院校总数），
     * 默认 1000 可覆盖全量约 1000 所院校；院校数超过上限时以哈希顺序均匀截断。
     */
    private int recallLimit = 1000;

    /**
     * 降级热门榜单（hotFallback）限定的热门门类代码（逗号分隔，审查 P2-2）：
     * 只统计当前目录年度、这些门类下的招生行，避免降级路径对全表开窗与全表聚合。
     */
    private String hotFallbackGates = "08,12,02,04,10";

    /** 降级热门榜单本地缓存秒数（不写入用户分桶缓存；<=0 不缓存），避免过载时反复执行降级 SQL */
    private int hotCacheSeconds = 60;

    /** 降级热门榜单的独立短超时（毫秒，审查 P2-2）：超过后返回上一次的热门结果或空列表，不阻塞请求线程 */
    private long fallbackTimeoutMs = 800;

    /** ItemCF 行为扫描时间窗口（天）：只统计近期收藏行为；<=0 表示不限时间 */
    private int cfWindowDays = 180;

    /** ItemCF 行为扫描条数上限（按时间倒序截取，避免全表加载用户行为） */
    private int cfScanLimit = 20000;
}
