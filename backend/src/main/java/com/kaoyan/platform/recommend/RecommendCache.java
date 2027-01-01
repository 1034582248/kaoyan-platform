package com.kaoyan.platform.recommend;

import com.kaoyan.platform.dto.RecommendItem;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 推荐结果分桶缓存。
 *
 * <p>分桶维度 = 「门类（专业代码前 2 位）+ 分数段（如每 10 分一桶）」，同一桶内的条目再按精确意向指纹
 * （用户 + 专业/分数/地区/层次/科目 + 收藏指纹）区分：</p>
 * <ul>
 *   <li>分桶用于命名空间隔离、桶内容量上限与整桶清理（更换目录年度时一次性清空），避免旧用户
 *       长期占满内存、也避免不同门类的热点互相挤占；</li>
 *   <li>桶内仍按精确指纹命中——录取概率、冲稳保与推荐依据都依赖精确分数与个人收藏，
 *       同桶内不同分数/不同收藏的用户不能串用彼此的结果。</li>
 * </ul>
 * <p>线程安全：桶表与桶内条目均为 ConcurrentHashMap，结构变更（淘汰）在桶锁内二次校验。</p>
 */
public class RecommendCache {

    /** 分桶键：门类 + 分数段下界（如 320） */
    public record BucketKey(String gate, int scoreBand) {
    }

    /** 缓存统计（管理端巡检用） */
    public record Stats(int buckets, int entries, long hits, long misses, long evictions) {
    }

    private record Entry(List<RecommendItem> items, long expireAt) {
    }

    private static final class Bucket {
        final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
        volatile long lastAccess = System.currentTimeMillis();
    }

    private final Map<BucketKey, Bucket> buckets = new ConcurrentHashMap<>();
    private final int maxPerBucket;
    private final int maxBuckets;
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();
    private final AtomicLong evictions = new AtomicLong();

    public RecommendCache(int maxPerBucket, int maxBuckets) {
        this.maxPerBucket = Math.max(1, maxPerBucket);
        this.maxBuckets = Math.max(1, maxBuckets);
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

    /** 命中返回结果；过期条目按未命中处理并顺手清理 */
    public List<RecommendItem> get(BucketKey bucket, String key) {
        Bucket b = buckets.get(bucket);
        if (b == null) {
            misses.incrementAndGet();
            return null;
        }
        Entry e = b.entries.get(key);
        if (e == null || e.expireAt <= System.currentTimeMillis()) {
            if (e != null) {
                b.entries.remove(key, e);
            }
            misses.incrementAndGet();
            return null;
        }
        b.lastAccess = System.currentTimeMillis();
        hits.incrementAndGet();
        return e.items;
    }

    public void put(BucketKey bucketKey, String key, List<RecommendItem> items, long ttlMillis) {
        long now = System.currentTimeMillis();
        Bucket b = buckets.get(bucketKey);
        if (b == null) {
            evictBucketsIfNeeded(now);
            b = buckets.computeIfAbsent(bucketKey, k -> new Bucket());
        }
        b.entries.put(key, new Entry(items, now + Math.max(1, ttlMillis)));
        b.lastAccess = now;
        if (b.entries.size() > maxPerBucket) {
            synchronized (b) {
                if (b.entries.size() > maxPerBucket) {
                    b.entries.entrySet().removeIf(en -> en.getValue().expireAt <= now);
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
                        b.entries.remove(victim);
                        evictions.incrementAndGet();
                    }
                }
            }
        }
    }

    /** 桶数超限：先剔空桶/全过期桶，再淘汰最久未访问的桶 */
    private void evictBucketsIfNeeded(long now) {
        if (buckets.size() < maxBuckets) {
            return;
        }
        synchronized (this) {
            buckets.entrySet().removeIf(en -> {
                Bucket b = en.getValue();
                b.entries.entrySet().removeIf(e -> e.getValue().expireAt() <= now);
                return b.entries.isEmpty();
            });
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
                    evictions.addAndGet(removed.entries.size());
                }
            }
        }
    }

    public void clear() {
        buckets.clear();
    }

    public Stats stats() {
        int entries = buckets.values().stream().mapToInt(b -> b.entries.size()).sum();
        return new Stats(buckets.size(), entries, hits.get(), misses.get(), evictions.get());
    }
}
