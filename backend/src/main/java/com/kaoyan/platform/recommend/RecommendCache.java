package com.kaoyan.platform.recommend;

import com.kaoyan.platform.dto.RecommendItem;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 推荐结果分桶缓存（审查 P2-15 / P2-17 修正版）。
 *
 * <p>分桶维度 = 「门类（专业代码前 2 位）+ 分数段（如每 10 分一桶）」，同一桶内的条目按精确意向指纹
 * （专业/分数/地区/层次/科目 + 收藏指纹，<b>不含 userId</b>——相同意向与收藏的不同用户命中同一条目）区分：</p>
 * <ul>
 *   <li>分桶用于命名空间隔离、桶内容量上限与整桶清理（更换目录年度时一次性清空）；</li>
 *   <li>容量同时受三重限制：单桶条目数、桶数、以及<b>估算字节上限</b>（按条目内容的字符长度加权估算，
 *       不再只按条数，防止 4 万条 × 10~20KB 的堆占用失控）；</li>
 *   <li><b>世代号</b>：{@link #clear()} 递增世代号，{@link #put(BucketKey, String, List, long, long)}
 *       携带写入前的世代号，与当前世代不一致时丢弃写入，避免并发下把旧目录版本的条目写进清理后的缓存。</li>
 * </ul>
 * <p>线程安全：桶表与桶内条目均为 ConcurrentHashMap，结构变更（淘汰）在桶锁/全局锁内二次校验。</p>
 */
public class RecommendCache {

    /** 分桶键：门类 + 分数段下界（如 320） */
    public record BucketKey(String gate, int scoreBand) {
    }

    /** 缓存统计（管理端巡检用）：条目数、命中/未命中/淘汰/清理次数、估算字节数 */
    public record Stats(int buckets, int entries, long hits, long misses, long evictions, long bytes, long clears) {
    }

    private record Entry(List<RecommendItem> items, long expireAt, long bytes) {
    }

    private static final class Bucket {
        final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
        volatile long lastAccess = System.currentTimeMillis();
    }

    /** 默认估算字节上限：64MB（与 kaoyan.recommend.cache-max-bytes 默认值一致） */
    public static final long DEFAULT_MAX_BYTES = 64L * 1024 * 1024;

    private final Map<BucketKey, Bucket> buckets = new ConcurrentHashMap<>();
    private final int maxPerBucket;
    private final int maxBuckets;
    private final long maxBytes;
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();
    private final AtomicLong evictions = new AtomicLong();
    private final AtomicLong clears = new AtomicLong();
    private final AtomicLong generation = new AtomicLong();
    /** 近似字节计数（淘汰决策用；stats() 以实时汇总为准） */
    private final AtomicLong approxBytes = new AtomicLong();

    public RecommendCache(int maxPerBucket, int maxBuckets) {
        this(maxPerBucket, maxBuckets, DEFAULT_MAX_BYTES);
    }

    public RecommendCache(int maxPerBucket, int maxBuckets, long maxBytes) {
        this.maxPerBucket = Math.max(1, maxPerBucket);
        this.maxBuckets = Math.max(1, maxBuckets);
        this.maxBytes = maxBytes <= 0 ? DEFAULT_MAX_BYTES : maxBytes;
    }

    /** 门类：专业代码前 2 位；缺失/非法时归入 ALL 桶 */
    public static String gateOf(String majorCode) {
        if (majorCode == null) {
            return "ALL";
        }
        String code = majorCode.trim();
        return code.length() >= 2 ? code.substring(0, 2) : "ALL";
    }

    /** 分数段下界：如 score=327、band=10 → 320；band<=0 时退化为精确分数 */
    public static int scoreBandOf(Integer score, int band) {
        int b = band <= 0 ? 1 : band;
        int s = score == null ? 0 : Math.max(0, score);
        return (s / b) * b;
    }

    /** 当前世代号：调用方在计算前取得，写入时回传以检测期间是否发生过 clear() */
    public long generation() {
        return generation.get();
    }

    /** 命中返回结果；过期条目按未命中处理并顺手清理 */
    public List<RecommendItem> get(BucketKey bucket, String key) {
        Bucket b = buckets.get(bucket);
        if (b == null) {
            misses.incrementAndGet();
            return null;
        }
        Entry e = b.entries.get(key);
        if (e == null || e.expireAt <= System.currentTimeMillis()) {
            if (e != null && b.entries.remove(key, e)) {
                approxBytes.addAndGet(-e.bytes);
            }
            misses.incrementAndGet();
            return null;
        }
        b.lastAccess = System.currentTimeMillis();
        hits.incrementAndGet();
        return e.items;
    }

    /** 写入条目（以当前世代号为准）；返回是否写入成功 */
    public boolean put(BucketKey bucketKey, String key, List<RecommendItem> items, long ttlMillis) {
        return put(bucketKey, key, items, ttlMillis, generation.get());
    }

    /**
     * 写入条目：仅当 {@code expectedGeneration == 当前世代} 时写入。
     * 写入后依次做单桶条目上限淘汰与全局估算字节上限淘汰。
     *
     * @return true 已写入；false 期间缓存被清理（世代已变化），本次写入被丢弃
     */
    public boolean put(BucketKey bucketKey, String key, List<RecommendItem> items, long ttlMillis, long expectedGeneration) {
        if (expectedGeneration != generation.get()) {
            return false;
        }
        long now = System.currentTimeMillis();
        long weight = estimateBytes(items);
        Bucket b = buckets.get(bucketKey);
        if (b == null) {
            evictBucketsIfNeeded(now);
            if (expectedGeneration != generation.get()) {
                return false; // evictBucketsIfNeeded 期间可能发生了 clear
            }
            b = buckets.computeIfAbsent(bucketKey, k -> new Bucket());
        }
        Entry prev = b.entries.put(key, new Entry(items, now + Math.max(1, ttlMillis), weight));
        if (prev != null) {
            approxBytes.addAndGet(-prev.bytes);
        }
        approxBytes.addAndGet(weight);
        b.lastAccess = now;

        if (b.entries.size() > maxPerBucket) {
            synchronized (b) {
                if (b.entries.size() > maxPerBucket) {
                    for (Map.Entry<String, Entry> en : b.entries.entrySet()) {
                        if (en.getValue().expireAt <= now && b.entries.remove(en.getKey(), en.getValue())) {
                            approxBytes.addAndGet(-en.getValue().bytes);
                        }
                    }
                    while (b.entries.size() > maxPerBucket) {
                        String victim = null;
                        long earliest = Long.MAX_VALUE;
                        for (Map.Entry<String, Entry> en : b.entries.entrySet()) {
                            if (en.getValue().expireAt < earliest) {
                                earliest = en.getValue().expireAt;
                                victim = en.getKey();
                            }
                        }
                        if (victim == null) {
                            break;
                        }
                        Entry removed = b.entries.remove(victim);
                        if (removed != null) {
                            approxBytes.addAndGet(-removed.bytes);
                            evictions.incrementAndGet();
                        }
                    }
                }
            }
        }
        if (approxBytes.get() > maxBytes) {
            evictByBytes(now);
        }
        return true;
    }

    /** 全局字节上限：在全局锁内清理过期条目，仍超限则按最早到期顺序淘汰，直到回落至上限内 */
    private void evictByBytes(long now) {
        synchronized (this) {
            if (approxBytes.get() <= maxBytes) {
                return;
            }
            long reclaimed = 0;
            for (Bucket b : buckets.values()) {
                for (Map.Entry<String, Entry> en : b.entries.entrySet()) {
                    if (en.getValue().expireAt <= now && b.entries.remove(en.getKey(), en.getValue())) {
                        reclaimed += en.getValue().bytes;
                        evictions.incrementAndGet();
                    }
                }
            }
            if (reclaimed > 0) {
                approxBytes.addAndGet(-reclaimed);
            }
            while (approxBytes.get() > maxBytes) {
                Bucket vb = null;
                String vk = null;
                long earliest = Long.MAX_VALUE;
                for (Bucket b : buckets.values()) {
                    for (Map.Entry<String, Entry> en : b.entries.entrySet()) {
                        if (en.getValue().expireAt < earliest) {
                            earliest = en.getValue().expireAt;
                            vb = b;
                            vk = en.getKey();
                        }
                    }
                }
                if (vb == null || vk == null) {
                    break;
                }
                Entry removed = vb.entries.remove(vk);
                if (removed != null) {
                    approxBytes.addAndGet(-removed.bytes);
                    evictions.incrementAndGet();
                }
            }
            // 字节淘汰后可能出现空桶：顺带回收，不计入淘汰计数（桶本身无条目）
            buckets.entrySet().removeIf(en -> en.getValue().entries.isEmpty());
        }
    }

    /** 桶数超限：先剔空桶/全过期桶，再淘汰最久未访问的桶 */
    private void evictBucketsIfNeeded(long now) {
        if (buckets.size() < maxBuckets) {
            return;
        }
        synchronized (this) {
            long reclaimed = 0;
            for (Map.Entry<BucketKey, Bucket> en : buckets.entrySet()) {
                Bucket b = en.getValue();
                for (Map.Entry<String, Entry> ee : b.entries.entrySet()) {
                    if (ee.getValue().expireAt <= now && b.entries.remove(ee.getKey(), ee.getValue())) {
                        reclaimed += ee.getValue().bytes;
                    }
                }
            }
            if (reclaimed > 0) {
                approxBytes.addAndGet(-reclaimed);
            }
            buckets.entrySet().removeIf(en -> en.getValue().entries.isEmpty());
            while (buckets.size() >= maxBuckets) {
                BucketKey victim = null;
                long oldest = Long.MAX_VALUE;
                for (Map.Entry<BucketKey, Bucket> en : buckets.entrySet()) {
                    if (en.getValue().lastAccess < oldest) {
                        oldest = en.getValue().lastAccess;
                        victim = en.getKey();
                    }
                }
                if (victim == null) {
                    break;
                }
                Bucket removed = buckets.remove(victim);
                if (removed != null) {
                    long w = 0;
                    for (Entry e : removed.entries.values()) {
                        w += e.bytes;
                    }
                    approxBytes.addAndGet(-w);
                    evictions.addAndGet(removed.entries.size());
                }
            }
        }
    }

    /**
     * 清空全部桶与条目，并递增世代号：正在进行中的旧计算回写时因世代不匹配被丢弃。
     * 累计计数（hits/misses/evictions）保留，清理次数单独累计。
     */
    public void clear() {
        synchronized (this) {
            buckets.clear();
            approxBytes.set(0);
            clears.incrementAndGet();
            generation.incrementAndGet();
        }
    }

    /** 统计：字节数按条目实际内容估算求和（与淘汰时的近似计数口径一致） */
    public Stats stats() {
        int entries = 0;
        long bytes = 0;
        for (Bucket b : buckets.values()) {
            entries += b.entries.size();
            for (Entry e : b.entries.values()) {
                bytes += e.bytes;
            }
        }
        return new Stats(buckets.size(), entries, hits.get(), misses.get(), evictions.get(), bytes, clears.get());
    }

    /**
     * 估算一条缓存结果占用的堆字节数（保守口径）：对象头/引用按 320 字节打底，
     * 字符串按 UTF-16 2 字节/字符 + 40 字节对象头估算。
     */
    static long estimateBytes(List<RecommendItem> items) {
        if (items == null) {
            return 64;
        }
        long total = 96 + 32L * items.size();
        for (RecommendItem it : items) {
            total += 160; // RecommendItem 对象本身（十余个字段 + record 头）
            total += str(it.schoolName()) + str(it.province()) + str(it.city()) + str(it.level())
                    + str(it.type()) + str(it.majorCode()) + str(it.majorName()) + str(it.initialExam())
                    + str(it.retestExam());
            if (it.reasons() != null) {
                total += 24L + 40L * it.reasons().size();
                for (String r : it.reasons()) {
                    total += str(r);
                }
            }
        }
        return total;
    }

    private static long str(String s) {
        return s == null ? 0 : 40L + 2L * s.length();
    }
}
