package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.config.RecommendProperties;
import com.kaoyan.platform.dto.RecommendItem;
import com.kaoyan.platform.entity.AdmissionData;
import com.kaoyan.platform.entity.MajorEnrollment;
import com.kaoyan.platform.entity.RecommendRecord;
import com.kaoyan.platform.entity.SchoolInfo;
import com.kaoyan.platform.entity.UserBehavior;
import com.kaoyan.platform.entity.UserIntent;
import com.kaoyan.platform.mapper.AdmissionDataMapper;
import com.kaoyan.platform.mapper.MajorEnrollmentMapper;
import com.kaoyan.platform.mapper.RecommendRecordMapper;
import com.kaoyan.platform.mapper.SchoolInfoMapper;
import com.kaoyan.platform.mapper.UserBehaviorMapper;
import com.kaoyan.platform.mapper.UserIntentMapper;
import com.kaoyan.platform.recommend.RecommendCache;
import com.kaoyan.platform.recommend.RecommendEngine;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 智能推荐服务：
 * 召回（内容过滤：专业代码前缀 + 最新年度）→ 排序（AHP-熵权法组合赋权 + TOPSIS 贴近度）
 * → 融合（基于收藏行为的 ItemCF 协同过滤）→ 可解释输出（推荐依据逐条给出）。
 *
 * <p>工程保障：分桶结果缓存（门类+分数段分桶、桶内精确指纹命中、目录年度变化整体失效）、
 * 计算超时降级为热门榜单、推荐记录按用户保留最近 N 条。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecommendService {

    /** 指标顺序：0分数匹配 1层次匹配 2地区匹配 3科目一致性 4竞争稳定度 */
    public static final String[] METRICS = {"分数匹配度", "院校层次匹配度", "地区匹配度", "初试科目一致性", "竞争稳定度"};
    private static final Map<String, Integer> LEVEL_RANK = Map.of("985", 4, "211", 3, "双一流", 2, "普通", 1);

    private final UserIntentMapper intentMapper;
    private final MajorEnrollmentMapper enrollmentMapper;
    private final AdmissionDataMapper admissionMapper;
    private final SchoolInfoMapper schoolMapper;
    private final UserBehaviorMapper behaviorMapper;
    private final RecommendRecordMapper recommendMapper;
    private final RecommendProperties props;

    /**
     * 推荐结果分桶缓存：外桶 = 门类 + 分数段，桶内 key = userId|意向指纹|收藏指纹（精确命中）。
     * 目录年度（major_enrollment.MAX(year)）变化时整体失效。
     */
    private RecommendCache cache;

    /** 缓存当前对应的目录年度与其最近一次校验时间 */
    private volatile Integer catalogYear;
    private volatile long catalogCheckedAt;

    /**
     * 推荐计算线程池：有界线程 + 有界队列 + AbortPolicy。
     * 不用 Executors.newFixedThreadPool：它的队列是无界 LinkedBlockingQueue，慢查询会把请求无限堆积，
     * 最终所有推荐请求都排在慢任务后面（表现为"全站推荐长期降级"）。
     */
    private ThreadPoolExecutor executor;

    @PostConstruct
    public void initExecutor() {
        int threads = props.getCalcThreads() > 0
                ? props.getCalcThreads()
                : Math.max(2, Runtime.getRuntime().availableProcessors() / 2);
        int queueSize = Math.max(1, props.getCalcQueueSize());
        AtomicInteger seq = new AtomicInteger(1);
        executor = new ThreadPoolExecutor(threads, threads, 60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueSize),
                r -> {
                    Thread t = new Thread(r, "recommend-calc-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
        executor.allowCoreThreadTimeOut(true);
        cache = new RecommendCache(props.getCacheMaxPerBucket(), props.getCacheMaxBuckets());
        log.info("推荐计算线程池已就绪：线程数 {}，排队上限 {}；分桶缓存：分数段 {} 分 / 单桶上限 {} / 桶数上限 {}",
                threads, queueSize, props.getCacheScoreBand(), props.getCacheMaxPerBucket(), props.getCacheMaxBuckets());
    }

    @PreDestroy
    public void shutdown() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    // ==================== 对外接口 ====================

    /**
     * 生成推荐（含缓存、超时降级、落库与记录清理）。
     *
     * @param scoreOverride 预估分覆盖参数（可选）：传入时仅用于本次试算，不修改报考意向、不写推荐历史
     */
    public List<RecommendItem> recommend(Long userId, Integer scoreOverride) {
        UserIntent intent = intentMapper.selectOne(
                new LambdaQueryWrapper<UserIntent>().eq(UserIntent::getUserId, userId));
        if (intent == null) {
            throw new BizException("请先在“报考意向”中填写目标专业与预估成绩后再生成推荐");
        }
        boolean override = scoreOverride != null && scoreOverride > 0 && scoreOverride <= 700;
        if (override) {
            intent = withScore(intent, scoreOverride);
        }
        final UserIntent effectiveIntent = intent;
        Set<Long> myFavs = myFavorites(userId);
        ensureCatalogFresh();
        RecommendCache.BucketKey bucketKey = new RecommendCache.BucketKey(
                RecommendCache.gateOf(effectiveIntent.getMajorCode()),
                RecommendCache.scoreBandOf(effectiveIntent.getPredictScore(), props.getCacheScoreBand()));
        String key = cacheKey(userId, effectiveIntent, myFavs);
        List<RecommendItem> hit = cache.get(bucketKey, key);
        if (hit != null) {
            return hit;
        }

        List<RecommendItem> items;
        try {
            Future<List<Scored>> future = executor.submit(() -> rank(effectiveIntent, myFavs, true, true));
            try {
                List<Scored> scored = future.get(props.getTimeoutMs(), TimeUnit.MILLISECONDS);
                items = toItems(effectiveIntent, scored, false);
                if (!override) {
                    saveRecords(userId, scored, items);
                }
            } catch (TimeoutException e) {
                // 注意：cancel(true) 只能中断线程，无法中断已经在执行的 JDBC 查询。
                // 真正的兜底是"有界线程池 + 有界队列"：慢查询最多占住 calcThreads 个线程，
                // 后续请求在提交阶段就被拒绝并快速降级，不会堆在无界队列里拖垮全部推荐请求。
                future.cancel(true);
                log.warn("推荐计算超时（>{}ms），降级为热门院校榜单，userId={}，线程池运行中 {} / 排队 {}",
                        props.getTimeoutMs(), userId, executor.getActiveCount(), executor.getQueue().size());
                items = hotFallback();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                future.cancel(true);
                items = hotFallback();
            } catch (ExecutionException e) {
                log.error("推荐计算异常，降级为热门院校榜单，userId={}", userId, e.getCause());
                items = hotFallback();
            }
        } catch (RejectedExecutionException e) {
            log.warn("推荐计算线程池已饱和（运行中 {} / 排队 {}），直接降级为热门院校榜单，userId={}",
                    executor.getActiveCount(), executor.getQueue().size(), userId);
            items = hotFallback();
        }
        cache.put(bucketKey, key, items, props.getCacheSeconds() * 1000);
        return items;
    }

    /**
     * 目录年度校验：缓存结果依赖当年度专业目录与分数线数据，MAX(year) 变化即把全部分桶整体失效
     * （全量化后每年 9~10 月目录发布、次年 3 月分数线公布都会触发）。按 catalogCheckSeconds 节流，<=0 每次校验。
     */
    private void ensureCatalogFresh() {
        long now = System.currentTimeMillis();
        Integer cached = catalogYear;
        if (cached != null && props.getCatalogCheckSeconds() > 0
                && now - catalogCheckedAt < props.getCatalogCheckSeconds() * 1000L) {
            return;
        }
        Integer latest = enrollmentMapper.latestCatalogYear();
        catalogCheckedAt = now;
        if (cached == null) {
            catalogYear = latest;
        } else if (!cached.equals(latest)) {
            RecommendCache.Stats before = cache.stats();
            catalogYear = latest;
            cache.clear();
            log.info("目录年度由 {} 变为 {}，推荐缓存已整体失效（清理前 {} 桶 / {} 条）",
                    cached, latest, before.buckets(), before.entries());
        }
    }

    /** 缓存运行指标（管理端巡检用）：桶数、条目数、命中/未命中/淘汰计数、当前目录年度 */
    public Map<String, Object> cacheStats() {
        RecommendCache.Stats s = cache == null ? new RecommendCache.Stats(0, 0, 0, 0, 0) : cache.stats();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("buckets", s.buckets());
        m.put("entries", s.entries());
        m.put("hits", s.hits());
        m.put("misses", s.misses());
        m.put("evictions", s.evictions());
        m.put("maxPerBucket", props.getCacheMaxPerBucket());
        m.put("maxBuckets", props.getCacheMaxBuckets());
        m.put("scoreBand", props.getCacheScoreBand());
        m.put("catalogYear", catalogYear);
        return m;
    }

    /** 推荐历史（按时间倒序，同一批次聚合展示） */
    public List<Map<String, Object>> history(Long userId, int limit) {
        List<RecommendRecord> records = recommendMapper.selectList(new LambdaQueryWrapper<RecommendRecord>()
                .eq(RecommendRecord::getUserId, userId)
                .orderByDesc(RecommendRecord::getCreateTime)
                .last("LIMIT " + Math.max(1, Math.min(limit, 200))));
        if (records.isEmpty()) {
            return List.of();
        }
        Map<Long, SchoolInfo> schoolMap = schoolMapper.selectBatchIds(
                        records.stream().map(RecommendRecord::getSchoolId).distinct().toList())
                .stream().collect(Collectors.toMap(SchoolInfo::getId, s -> s));
        List<Map<String, Object>> result = new ArrayList<>();
        for (RecommendRecord r : records) {
            SchoolInfo s = schoolMap.get(r.getSchoolId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", r.getId());
            item.put("schoolId", r.getSchoolId());
            item.put("schoolName", s == null ? "（院校已删除）" : s.getName());
            item.put("province", s == null ? "" : s.getProvince());
            item.put("level", s == null ? "" : s.getLevel());
            item.put("score", r.getScore());
            item.put("reasons", r.getReasons() == null ? List.of() : Arrays.asList(r.getReasons().split("｜")));
            item.put("time", r.getCreateTime());
            result.add(item);
        }
        return result;
    }

    // ==================== 核心排序（供评测复用） ====================

    /**
     * 召回 + 排序 + 融合。
     *
     * @param useCf       是否融合协同过滤（消融实验开关）
     * @param useEntropy  是否使用熵权法客观权重（false 时退化为纯 AHP 主观权重）
     */
    public List<Scored> rank(UserIntent intent, Set<Long> myFavs, boolean useCf, boolean useEntropy) {
        // ---------- 1. 召回：内容过滤（SQL 侧按专业代码前缀过滤 + 同校同专业取最新年度 + LIMIT） ----------
        String majorPrefix = intent != null && intent.getMajorCode() != null && intent.getMajorCode().length() >= 4
                ? intent.getMajorCode().substring(0, 4) : null;
        List<Candidate> candidates = dedup(enrollmentMapper.recallLatest(
                majorPrefix == null ? "" : majorPrefix, props.getRecallLimit()));
        if (candidates.isEmpty() && majorPrefix != null) {
            // 放宽：按学科门类（前 2 位）召回
            String gate = majorPrefix.substring(0, 2);
            candidates = dedup(enrollmentMapper.recallLatest(gate, props.getRecallLimit()));
        }
        if (candidates.isEmpty()) {
            return List.of();
        }

        // ---------- 2. 批量加载院校与录取数据 ----------
        Map<Long, SchoolInfo> schoolMap = schoolMapper.selectBatchIds(
                        candidates.stream().map(c -> c.enrollment.getSchoolId()).distinct().toList())
                .stream().collect(Collectors.toMap(SchoolInfo::getId, s -> s));
        Map<Long, List<AdmissionData>> ads = admissionMapper.selectList(new LambdaQueryWrapper<AdmissionData>()
                        .in(AdmissionData::getEnrollmentId,
                                candidates.stream().map(c -> c.enrollment.getId()).toList())
                        .orderByAsc(AdmissionData::getYear))
                .stream().collect(Collectors.groupingBy(AdmissionData::getEnrollmentId));

        List<Candidate> valid = new ArrayList<>();
        for (Candidate c : candidates) {
            c.school = schoolMap.get(c.enrollment.getSchoolId());
            if (c.school == null) {
                continue;
            }
            c.recent = recentYears(ads.getOrDefault(c.enrollment.getId(), List.of()));
            valid.add(c);
        }
        if (valid.isEmpty()) {
            return List.of();
        }

        // ---------- 3. 指标矩阵（效益型） ----------
        int m = valid.size();
        double[][] matrix = new double[m][METRICS.length];
        int predict = intent == null || intent.getPredictScore() == null ? 0 : intent.getPredictScore();
        for (int i = 0; i < m; i++) {
            Candidate c = valid.get(i);
            c.avgLine = c.recent.stream().filter(a -> a.getScoreLine() != null)
                    .mapToInt(AdmissionData::getScoreLine).average().orElse(0);
            c.wLine = weightedLine(c.recent);
            double[] ratios = c.recent.stream()
                    .filter(a -> a.getApplyNum() != null && a.getApplyNum() > 0
                            && a.getActualNum() != null && a.getActualNum() > 0)
                    .mapToDouble(a -> (double) a.getApplyNum() / a.getActualNum()).toArray();
            c.avgRatio = ratios.length == 0 ? 0 : Arrays.stream(ratios).average().orElse(0);
            c.applyAvg = (int) c.recent.stream().mapToInt(a -> a.getApplyNum() == null ? 0 : a.getApplyNum())
                    .average().orElse(0);
            c.actualAvg = (int) c.recent.stream().mapToInt(a -> a.getActualNum() == null ? 0 : a.getActualNum())
                    .average().orElse(0);

            // 0 分数匹配度
            double diff = Math.abs(predict - c.avgLine);
            double fit = Math.max(0, 1 - diff / props.getScoreTolerance());
            matrix[i][0] = c.avgLine <= 0 ? 0.5 : (predict >= c.avgLine ? fit : fit * 0.6); // 低于复试线做风险惩罚
            // 1 层次匹配度
            matrix[i][1] = levelFit(intent == null ? null : intent.getPreferLevel(), c.school.getLevel());
            // 2 地区匹配度
            matrix[i][2] = regionFit(intent == null ? null : intent.getTargetRegion(), c.school.getProvince());
            // 3 初试科目一致性
            matrix[i][3] = examFit(intent == null ? null : intent.getExpectExam(), c.enrollment.getInitialExam());
            // 4 竞争稳定度（录取率越高越稳，10% 封顶）
            matrix[i][4] = c.avgRatio <= 0 ? 0 : Math.min(1.0, (1.0 / c.avgRatio) / 0.1);
        }

        // ---------- 4. 排序：AHP + 熵权组合赋权，TOPSIS ----------
        Object[] ahpResult = RecommendEngine.ahpWeightsWithCR();
        double[] ahpW = (double[]) ahpResult[0];
        double cr = (double) ahpResult[1];
        if (cr >= 0.1) {
            throw new BizException("AHP 判断矩阵一致性检验未通过（CR=" + cr + "），请调整判断矩阵");
        }
        double[][] normalized = RecommendEngine.deepCopy(matrix);
        double[] entropyW = useEntropy
                ? RecommendEngine.entropyWeights(normalized)
                : new double[METRICS.length];
        if (!useEntropy) {
            normalized = RecommendEngine.deepCopy(matrix);
            minMaxNormalize(normalized);
        }
        double[] combinedW = RecommendEngine.combineWeights(ahpW, entropyW, props.getAhpAlpha());
        double[] topsis = RecommendEngine.topsis(normalized, combinedW);

        // ---------- 5. 融合：ItemCF ----------
        double[] cf = useCf ? itemCfScores(myFavs, valid) : new double[m];
        boolean hasCf = useCf && Arrays.stream(cf).anyMatch(v -> v > 0);

        List<Scored> scored = new ArrayList<>();
        for (int i = 0; i < m; i++) {
            Candidate c = valid.get(i);
            double finalScore = hasCf
                    ? (1 - props.getCfBeta()) * topsis[i] + props.getCfBeta() * cf[i]
                    : topsis[i];
            scored.add(new Scored(c.school, c.enrollment, c.recent, c.avgLine, c.wLine, c.avgRatio,
                    c.applyAvg, c.actualAvg, topsis[i], cf[i], finalScore, hasCf));
        }
        scored.sort(Comparator.comparingDouble(Scored::finalScore).reversed());
        return scored;
    }

    // ==================== 内部实现 ====================

    /** 复制意向并覆盖预估分（试算用，不触碰数据库） */
    private UserIntent withScore(UserIntent src, Integer score) {
        UserIntent copy = new UserIntent();
        copy.setUserId(src.getUserId());
        copy.setMajorCode(src.getMajorCode());
        copy.setMajorName(src.getMajorName());
        copy.setUndergradSchool(src.getUndergradSchool());
        copy.setPredictScore(score);
        copy.setTargetRegion(src.getTargetRegion());
        copy.setPreferLevel(src.getPreferLevel());
        copy.setExpectExam(src.getExpectExam());
        return copy;
    }

    /**
     * 录取概率（规则启发式，口径可解释）：
     * 加权复试线 = 近 N 年复试线按 0.5/0.3/0.2 加权（越近权重越大）；
     * 基准概率 = 50 + (预估分 − 加权复试线) × 1.8（每高 1 分约 +1.8%，限 [5,95]）；
     * 报录比修正 = (5 − 平均报录比) × 1（高于基准 5:1 时下调、低于时上调，限 ±12）；
     * 最终限 [3,97]。无复试线数据返回 null。
     */
    public static Integer admitProb(Integer predict, double weightedLine, double avgRatio) {
        if (predict == null || predict <= 0 || weightedLine <= 0) {
            return null;
        }
        double base = 50 + (predict - weightedLine) * 1.8;
        base = Math.max(5, Math.min(95, base));
        if (avgRatio > 0) {
            base += Math.max(-12, Math.min(12, 5 - avgRatio));
        }
        return (int) Math.round(Math.max(3, Math.min(97, base)));
    }

    /** 录取梯度：冲（< 60%）/ 稳（60%~79%）/ 保（≥ 80%）；无法估算为 null */
    public static String tierOf(Integer prob) {
        if (prob == null) {
            return null;
        }
        if (prob >= 80) {
            return "保";
        }
        return prob >= 60 ? "稳" : "冲";
    }

    /**
     * 录取规模变化率（%，正数为扩招）：取近 N 年中实际录取人数有效的年份（按年度升序），
     * 按「最新年 − 最早年」相对最早年的百分比变化计算；有效年份不足 2 年返回 null。
     */
    public static Double enrollGrowthPct(List<AdmissionData> recent) {
        List<AdmissionData> withActual = actualSeries(recent);
        if (withActual.size() < 2) {
            return null;
        }
        double earliest = withActual.get(0).getActualNum();
        double latest = withActual.get(withActual.size() - 1).getActualNum();
        return (latest - earliest) / earliest * 100.0;
    }

    /** 扩缩招信号：变化率 ≥ +5% 为扩招、≤ −5% 为缩招、其余为持平；无法计算返回 null */
    public static String enrollTrend(List<AdmissionData> recent) {
        Double growth = enrollGrowthPct(recent);
        if (growth == null) {
            return null;
        }
        if (growth >= 5) {
            return "扩招";
        }
        return growth <= -5 ? "缩招" : "持平";
    }

    /** 实际录取人数有效的年份（按年度升序） */
    private static List<AdmissionData> actualSeries(List<AdmissionData> recent) {
        if (recent == null) {
            return List.of();
        }
        return recent.stream()
                .filter(a -> a.getActualNum() != null && a.getActualNum() > 0)
                .sorted(Comparator.comparing(AdmissionData::getYear))
                .toList();
    }

    /** 报考人数有效的年份（按年度升序） */
    private static List<AdmissionData> applySeries(List<AdmissionData> recent) {
        if (recent == null) {
            return List.of();
        }
        return recent.stream()
                .filter(a -> a.getApplyNum() != null && a.getApplyNum() > 0)
                .sorted(Comparator.comparing(AdmissionData::getYear))
                .toList();
    }

    private List<Candidate> dedup(List<MajorEnrollment> list) {
        Map<String, Candidate> map = new LinkedHashMap<>();
        for (MajorEnrollment e : list) {
            String key = e.getSchoolId() + "@" + e.getMajorCode();
            Candidate exist = map.get(key);
            if (exist == null || e.getYear() > exist.enrollment.getYear()) {
                map.put(key, new Candidate(e));
            }
        }
        return new ArrayList<>(map.values());
    }

    /** ItemCF：基于全体用户收藏共现计算院校相似度，与"我已收藏院校"的相似度加和后归一化 */
    private double[] itemCfScores(Set<Long> myFavs, List<Candidate> candidates) {
        double[] scores = new double[candidates.size()];
        if (myFavs.isEmpty()) {
            return scores; // 冷启动：无行为数据，退化为纯内容过滤
        }
        List<UserBehavior> favs = behaviorMapper.selectList(new LambdaQueryWrapper<UserBehavior>()
                .eq(UserBehavior::getBehaviorType, UserBehavior.TYPE_FAVORITE)
                .ge(props.getCfWindowDays() > 0, UserBehavior::getCreateTime,
                        LocalDateTime.now().minusDays(Math.max(1, props.getCfWindowDays())))
                .orderByDesc(UserBehavior::getCreateTime)
                .last("LIMIT " + Math.max(1, props.getCfScanLimit())));
        if (favs.isEmpty()) {
            return scores;
        }
        Map<Long, Set<Long>> schoolUsers = new HashMap<>();
        for (UserBehavior b : favs) {
            schoolUsers.computeIfAbsent(b.getSchoolId(), k -> new HashSet<>()).add(b.getUserId());
        }
        for (int i = 0; i < candidates.size(); i++) {
            Long cand = candidates.get(i).enrollment.getSchoolId();
            if (myFavs.contains(cand)) {
                scores[i] = 0.2; // 已收藏院校降低重复推荐权重
                continue;
            }
            Set<Long> a = schoolUsers.getOrDefault(cand, Set.of());
            if (a.isEmpty()) {
                continue;
            }
            double sum = 0;
            for (Long fav : myFavs) {
                Set<Long> b = schoolUsers.getOrDefault(fav, Set.of());
                if (b.isEmpty()) {
                    continue;
                }
                Set<Long> inter = new HashSet<>(a);
                inter.retainAll(b);
                if (!inter.isEmpty()) {
                    sum += inter.size() / Math.sqrt((double) a.size() * b.size());
                }
            }
            scores[i] = sum;
        }
        double max = Arrays.stream(scores).max().orElse(0);
        if (max > 0) {
            for (int i = 0; i < scores.length; i++) {
                scores[i] = scores[i] / max;
            }
        }
        return scores;
    }

    private List<RecommendItem> toItems(UserIntent intent, List<Scored> scored, boolean degraded) {
        List<RecommendItem> items = new ArrayList<>();
        int topN = Math.min(props.getTopN(), scored.size());
        int predict = intent == null || intent.getPredictScore() == null ? 0 : intent.getPredictScore();
        for (int i = 0; i < topN; i++) {
            Scored s = scored.get(i);
            Integer prob = admitProb(predict, s.wLine, s.avgRatio);
            String tier = tierOf(prob);
            Double growth = enrollGrowthPct(s.recent);
            items.add(new RecommendItem(
                    s.school.getId(), s.school.getName(), s.school.getProvince(), s.school.getCity(),
                    s.school.getLevel(), s.school.getType(),
                    s.enrollment.getMajorCode(), s.enrollment.getMajorName(),
                    s.enrollment.getInitialExam(), s.enrollment.getRetestExam(),
                    s.enrollment.getPlanNum(), (int) s.avgLine, round1(s.avgRatio),
                    round3(s.topsis), round3(s.cf), round3(s.finalScore),
                    s.wLine > 0 ? (int) Math.round(s.wLine) : null, prob, tier,
                    enrollTrend(s.recent), growth == null ? null : round1(growth), degraded,
                    buildReasons(intent, s)));
        }
        return items;
    }

    /** 超时/异常降级：按近 N 年报考热度返回热门院校榜单（SQL 侧去重 + 按热度排序 + LIMIT） */
    private List<RecommendItem> hotFallback() {
        List<Candidate> candidates = dedup(enrollmentMapper.hotEnrollments(props.getRecallLimit()));
        Map<Long, SchoolInfo> schoolMap = schoolMapper.selectBatchIds(
                        candidates.stream().map(c -> c.enrollment.getSchoolId()).distinct().toList())
                .stream().collect(Collectors.toMap(SchoolInfo::getId, s -> s));
        Map<Long, List<AdmissionData>> ads = admissionMapper.selectList(new LambdaQueryWrapper<AdmissionData>()
                        .in(AdmissionData::getEnrollmentId, candidates.stream().map(c -> c.enrollment.getId()).toList())
                        .orderByAsc(AdmissionData::getYear))
                .stream().collect(Collectors.groupingBy(AdmissionData::getEnrollmentId));
        List<Scored> scored = new ArrayList<>();
        for (Candidate c : candidates) {
            c.school = schoolMap.get(c.enrollment.getSchoolId());
            if (c.school == null) {
                continue;
            }
            c.recent = recentYears(ads.getOrDefault(c.enrollment.getId(), List.of()));
            c.avgLine = c.recent.stream().filter(a -> a.getScoreLine() != null)
                    .mapToInt(AdmissionData::getScoreLine).average().orElse(0);
            c.wLine = weightedLine(c.recent);
            double[] ratios = c.recent.stream()
                    .filter(a -> a.getApplyNum() != null && a.getApplyNum() > 0
                            && a.getActualNum() != null && a.getActualNum() > 0)
                    .mapToDouble(a -> (double) a.getApplyNum() / a.getActualNum()).toArray();
            c.avgRatio = ratios.length == 0 ? 0 : Arrays.stream(ratios).average().orElse(0);
            c.applyAvg = (int) c.recent.stream().mapToInt(a -> a.getApplyNum() == null ? 0 : a.getApplyNum())
                    .average().orElse(0);
            c.actualAvg = (int) c.recent.stream().mapToInt(a -> a.getActualNum() == null ? 0 : a.getActualNum())
                    .average().orElse(0);
            scored.add(new Scored(c.school, c.enrollment, c.recent, c.avgLine, c.wLine, c.avgRatio,
                    c.applyAvg, c.actualAvg, 0, 0, c.applyAvg, false));
        }
        scored.sort(Comparator.comparingDouble(Scored::finalScore).reversed());
        List<RecommendItem> items = new ArrayList<>();
        int topN = Math.min(props.getTopN(), scored.size());
        for (int i = 0; i < topN; i++) {
            Scored s = scored.get(i);
            List<String> reasons = List.of(
                    "降级说明：推荐服务繁忙（超过 " + props.getTimeoutMs() + "ms 未返回），已返回热门院校榜单",
                    "热度依据：近 " + props.getRecentYears() + " 年平均报考约 " + s.applyAvg + " 人、录取约 " + s.actualAvg + " 人",
                    "分数参考：近 " + props.getRecentYears() + " 年复试线均值 " + (int) s.avgLine + " 分");
            items.add(new RecommendItem(s.school.getId(), s.school.getName(), s.school.getProvince(),
                    s.school.getCity(), s.school.getLevel(), s.school.getType(),
                    s.enrollment.getMajorCode(), s.enrollment.getMajorName(),
                    s.enrollment.getInitialExam(), s.enrollment.getRetestExam(),
                    s.enrollment.getPlanNum(), (int) s.avgLine, round1(s.avgRatio),
                    0, 0, round3(s.finalScore),
                    null, null, null, null, null, true, reasons));
        }
        return items;
    }

    /**
     * 招生规模依据：拟招人数 + 历年实际录取人数趋势（扩招/缩招/持平）+ 报考人数趋势。
     * 实际录取人数不足 2 年时如实说明「暂无法判断趋势」，不做推测。
     */
    private String enrollScaleReason(Scored s) {
        Integer plan = s.enrollment.getPlanNum();
        Integer year = s.enrollment.getYear();
        String planPart = plan != null && plan > 0
                ? year + " 拟招 " + plan + " 人"
                : "招生计划未公布";
        List<AdmissionData> actual = actualSeries(s.recent);
        if (actual.isEmpty()) {
            return "招生规模：" + planPart + "；暂无历年实际录取人数数据，无法判断扩招/缩招趋势";
        }
        String actualText = actual.stream()
                .map(a -> a.getYear() + " 年 " + a.getActualNum() + " 人")
                .collect(Collectors.joining(" → "));
        Double growth = enrollGrowthPct(s.recent);
        if (growth == null) {
            return "招生规模：" + planPart + "；实际录取 " + actualText
                    + "（仅 " + actual.size() + " 年数据，暂无法判断扩招/缩招趋势）";
        }
        String trend = enrollTrend(s.recent);
        String verdict = switch (trend) {
            case "扩招" -> String.format("扩招 %+.1f%%，招生规模扩大，录取机会相对增加", growth);
            case "缩招" -> String.format("缩招 %+.1f%%，招生规模收缩，需关注竞争加剧", growth);
            default -> String.format("基本持平（%+.1f%%）", growth);
        };
        List<AdmissionData> apply = applySeries(s.recent);
        String applyPart = "";
        if (apply.size() >= 2) {
            double applyGrowth = (apply.get(apply.size() - 1).getApplyNum() - (double) apply.get(0).getApplyNum())
                    / apply.get(0).getApplyNum() * 100.0;
            applyPart = "；报考人数 " + apply.stream()
                    .map(a -> a.getYear() + " 年 " + a.getApplyNum() + " 人")
                    .collect(Collectors.joining(" → ")) + String.format("（%+.1f%%）", applyGrowth);
        }
        return "招生规模：" + planPart + "；实际录取 " + actualText + "，" + verdict + applyPart;
    }

    private List<String> buildReasons(UserIntent intent, Scored s) {
        List<String> reasons = new ArrayList<>();
        int predict = intent == null || intent.getPredictScore() == null ? 0 : intent.getPredictScore();
        String window = "近 " + props.getRecentYears() + " 年";

        Integer prob = admitProb(predict, s.wLine, s.avgRatio);
        String tier = tierOf(prob);
        if (prob == null) {
            reasons.add("录取梯度：暂无复试线数据，无法估算录取概率（可参考下方分数匹配依据）");
        } else {
            String ratioPart = s.avgRatio > 0
                    ? String.format("，报录比 %.1f:1 修正 %+d", s.avgRatio, (int) Math.round(Math.max(-12, Math.min(12, 5 - s.avgRatio))))
                    : "";
            reasons.add(String.format("录取梯度：%s（录取概率约 %d%%）——按 %s 复试线加权 %d 分（0.5/0.3/0.2，越近权重越大）%s，" +
                            "基准 = 50 + (预估分 %d − 加权线) × 1.8，限 [3,97]",
                    tier, prob, window, (int) Math.round(s.wLine), ratioPart, predict));
        }

        List<AdmissionData> lineRows = s.recent.stream().filter(a -> a.getScoreLine() != null).toList();
        String linePart = lineRows.isEmpty() ? "暂无历史分数线数据"
                : String.format("%s复试线均值 %d 分（%s）", window, (int) s.avgLine,
                lineRows.stream().map(a -> a.getYear() + ":" + a.getScoreLine())
                        .collect(Collectors.joining("、")));
        String relation = s.avgLine <= 0 ? "暂无分数线，暂无法评估分数风险"
                : (predict >= s.avgLine
                ? "预估成绩高于复试线均值 " + (predict - (int) s.avgLine) + " 分，分数匹配风险较低"
                : "预估成绩低于复试线均值 " + ((int) s.avgLine - predict) + " 分，存在一定风险");
        reasons.add("分数匹配：" + linePart + "；" + relation);

        String expectExam = intent == null ? null : intent.getExpectExam();
        reasons.add("科目一致性：" + (examFit(expectExam, s.enrollment.getInitialExam()) >= 1
                ? "初试科目与目标科目一致"
                : "初试科目为 " + s.enrollment.getInitialExam() + "，与目标科目不完全一致，备考范围需调整"));

        String targetRegion = intent == null ? null : intent.getTargetRegion();
        reasons.add("地区：" + (targetRegion == null || targetRegion.isBlank()
                ? "未设置目标地区，按全国范围推荐"
                : (targetRegion.equals(s.school.getProvince())
                ? "位于目标地区 " + s.school.getProvince()
                : "位于 " + s.school.getProvince() + "，非目标地区 " + targetRegion)));

        String preferLevel = intent == null ? null : intent.getPreferLevel();
        reasons.add("层次：" + (preferLevel == null || preferLevel.isBlank()
                ? "未设置层次偏好"
                : (levelFit(preferLevel, s.school.getLevel()) >= 0.9
                ? "院校层次 " + s.school.getLevel() + "，符合期望层次"
                : "院校层次 " + s.school.getLevel() + "，与期望层次（" + preferLevel + "）存在差距")));

        reasons.add("竞争度：" + (s.avgRatio <= 0 ? "暂无报录数据"
                : String.format("%s平均报录比约 %.1f:1（年均报考约 %d 人、录取约 %d 人），%s",
                window, s.avgRatio, s.applyAvg, s.actualAvg,
                s.avgRatio >= 20 ? "竞争激烈" : s.avgRatio >= 10 ? "竞争较激烈" : "竞争适中")));

        reasons.add(enrollScaleReason(s));

        reasons.add(String.format("算法依据：AHP-熵权法组合赋权（α=%.1f）+ TOPSIS 贴近度 %.3f%s，排名越高综合越优",
                props.getAhpAlpha(), s.topsis,
                s.hasCf ? "，并融合基于收藏行为的 ItemCF 协同过滤（β=" + props.getCfBeta() + "）"
                        : "（冷启动：未融合协同过滤）"));
        return reasons;
    }

    private void saveRecords(Long userId, List<Scored> scored, List<RecommendItem> items) {
        int topN = Math.min(props.getTopN(), Math.min(scored.size(), items.size()));
        for (int i = 0; i < topN; i++) {
            RecommendRecord r = new RecommendRecord();
            r.setUserId(userId);
            r.setSchoolId(items.get(i).schoolId());
            r.setScore(items.get(i).score());
            r.setReasons(String.join("｜", items.get(i).reasons()));
            r.setCreateTime(LocalDateTime.now());
            recommendMapper.insert(r);
        }
        trimRecords(userId);
    }

    /** 保留每用户最近 recordKeep 条推荐记录，避免表无限膨胀 */
    private void trimRecords(Long userId) {
        long total = recommendMapper.selectCount(new LambdaQueryWrapper<RecommendRecord>()
                .eq(RecommendRecord::getUserId, userId));
        long extra = total - props.getRecordKeep();
        if (extra <= 0) {
            return;
        }
        List<RecommendRecord> old = recommendMapper.selectList(new LambdaQueryWrapper<RecommendRecord>()
                .eq(RecommendRecord::getUserId, userId)
                .orderByAsc(RecommendRecord::getCreateTime)
                .last("LIMIT " + extra));
        if (!old.isEmpty()) {
            recommendMapper.deleteBatchIds(old.stream().map(RecommendRecord::getId).toList());
        }
    }

    private Set<Long> myFavorites(Long userId) {
        return behaviorMapper.selectList(new LambdaQueryWrapper<UserBehavior>()
                        .eq(UserBehavior::getUserId, userId)
                        .eq(UserBehavior::getBehaviorType, UserBehavior.TYPE_FAVORITE))
                .stream().map(UserBehavior::getSchoolId).collect(Collectors.toCollection(HashSet::new));
    }

    private String cacheKey(Long userId, UserIntent intent, Set<Long> myFavs) {
        String intentFp = (intent.getMajorCode() == null ? "" : intent.getMajorCode()) + "|"
                + (intent.getPredictScore() == null ? "" : intent.getPredictScore()) + "|"
                + (intent.getTargetRegion() == null ? "" : intent.getTargetRegion()) + "|"
                + (intent.getPreferLevel() == null ? "" : intent.getPreferLevel()) + "|"
                + (intent.getExpectExam() == null ? "" : intent.getExpectExam());
        String favFp = myFavs.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
        return userId + "|" + intentFp + "|" + favFp;
    }

    /** 取近 N 年（输入须按年度升序） */
    private List<AdmissionData> recentYears(List<AdmissionData> sortedAsc) {
        int n = Math.max(1, props.getRecentYears());
        if (sortedAsc.size() <= n) {
            return sortedAsc;
        }
        return sortedAsc.subList(sortedAsc.size() - n, sortedAsc.size());
    }

    /** 近 N 年复试线加权均值（最新年 0.5、次新 0.3、再次 0.2；年份不足时按可得年份权重归一） */
    public static double weightedLine(List<AdmissionData> recent) {
        List<AdmissionData> withLine = recent.stream().filter(a -> a.getScoreLine() != null).toList();
        if (withLine.isEmpty()) {
            return 0;
        }
        double[] weights = {0.5, 0.3, 0.2};
        double sum = 0;
        double wsum = 0;
        for (int k = 0; k < withLine.size(); k++) {
            AdmissionData a = withLine.get(withLine.size() - 1 - k); // 从最新年份往前
            double w = weights[Math.min(k, weights.length - 1)];
            sum += a.getScoreLine() * w;
            wsum += w;
        }
        return wsum == 0 ? 0 : sum / wsum;
    }

    private void minMaxNormalize(double[][] matrix) {
        for (int j = 0; j < matrix[0].length; j++) {
            double min = Double.MAX_VALUE;
            double max = -Double.MAX_VALUE;
            for (double[] row : matrix) {
                min = Math.min(min, row[j]);
                max = Math.max(max, row[j]);
            }
            double range = max - min;
            for (double[] row : matrix) {
                row[j] = range == 0 ? 1.0 : (row[j] - min) / range;
            }
        }
    }

    private double levelFit(String prefer, String actual) {
        if (prefer == null || prefer.isBlank()) {
            return 0.7;
        }
        int p = LEVEL_RANK.getOrDefault(prefer, 2);
        int a = LEVEL_RANK.getOrDefault(actual, 1);
        int diff = Math.abs(p - a);
        return Math.max(0.3, 1 - diff * props.getLevelStep());
    }

    private double regionFit(String target, String actual) {
        if (target == null || target.isBlank()) {
            return 0.7;
        }
        return target.equals(actual) ? 1.0 : 0.35;
    }

    private double examFit(String expect, String actual) {
        if (expect == null || expect.isBlank() || actual == null) {
            return 0.7;
        }
        if (actual.contains(expect)) {
            return 1.0;
        }
        // "408 统考" 期望与 "408 计算机学科专业基础" 的一致性：取数字编码比较
        String code = extractCode(expect);
        return code != null && actual.contains(code) ? 1.0 : 0.5;
    }

    private String extractCode(String exam) {
        for (String part : exam.split("[^0-9]+")) {
            if (part.length() >= 3) {
                return part;
            }
        }
        return null;
    }

    private double round3(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    private double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    // ==================== 内部数据结构 ====================

    /** 排序后的候选结果（评测与解释共用） */
    public record Scored(SchoolInfo school, MajorEnrollment enrollment, List<AdmissionData> recent,
                         double avgLine, double wLine, double avgRatio, int applyAvg, int actualAvg,
                         double topsis, double cf, double finalScore, boolean hasCf) {
    }

    private static class Candidate {
        final MajorEnrollment enrollment;
        SchoolInfo school;
        List<AdmissionData> recent = List.of();
        double avgLine;
        double wLine;
        double avgRatio;
        int applyAvg;
        int actualAvg;

        Candidate(MajorEnrollment enrollment) {
            this.enrollment = enrollment;
        }
    }

}
