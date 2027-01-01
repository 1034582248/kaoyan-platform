package com.kaoyan.platform.recommend;

import com.kaoyan.platform.dto.RecommendItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 推荐分桶缓存单元测试：门类/分数段分桶、桶内精确命中、TTL、桶容量与桶数上限、清空与统计。
 */
class RecommendCacheTest {

    private static RecommendItem item(long schoolId) {
        return new RecommendItem(schoolId, "院校" + schoolId, "北京", "北京", "211", "理工",
                "081200", "计算机科学与技术", "408 计算机学科专业基础", null, 10, 320, 3.0,
                0.7, 0.2, 0.8, 320, 65, "稳", null, null, false, List.of());
    }

    @Test
    @DisplayName("门类取专业代码前两位，缺失/非法归入 ALL；分数段按桶宽向下取整")
    void bucketKeyHelpers() {
        assertThat(RecommendCache.gateOf("081200")).isEqualTo("08");
        assertThat(RecommendCache.gateOf("085404")).isEqualTo("08");
        assertThat(RecommendCache.gateOf("025100")).isEqualTo("02");
        assertThat(RecommendCache.gateOf(null)).isEqualTo("ALL");
        assertThat(RecommendCache.gateOf("")).isEqualTo("ALL");
        assertThat(RecommendCache.gateOf("8")).isEqualTo("ALL");

        assertThat(RecommendCache.scoreBandOf(327, 10)).isEqualTo(320);
        assertThat(RecommendCache.scoreBandOf(320, 10)).isEqualTo(320);
        assertThat(RecommendCache.scoreBandOf(329, 10)).isEqualTo(320);
        assertThat(RecommendCache.scoreBandOf(330, 10)).isEqualTo(330);
        assertThat(RecommendCache.scoreBandOf(null, 10)).isEqualTo(0);
        assertThat(RecommendCache.scoreBandOf(327, 0)).isEqualTo(327);
    }

    @Test
    @DisplayName("同桶内按精确 key 命中；不同 key 不串；不同桶互不可见")
    void hitOnlyWithinSameBucketAndExactKey() {
        RecommendCache cache = new RecommendCache(10, 10);
        RecommendCache.BucketKey cs320 = new RecommendCache.BucketKey("08", 320);
        RecommendCache.BucketKey cs330 = new RecommendCache.BucketKey("08", 330);
        List<RecommendItem> items = List.of(item(1));

        cache.put(cs320, "user1|081200|320", items, 60_000);

        assertThat(cache.get(cs320, "user1|081200|320")).isSameAs(items);
        assertThat(cache.get(cs320, "user2|081200|325")).isNull();
        assertThat(cache.get(cs330, "user1|081200|320")).isNull();

        RecommendCache.Stats stats = cache.stats();
        assertThat(stats.buckets()).isEqualTo(1);
        assertThat(stats.entries()).isEqualTo(1);
        assertThat(stats.hits()).isEqualTo(1);
        assertThat(stats.misses()).isEqualTo(2);
    }

    @Test
    @DisplayName("条目过期后按未命中处理并清理")
    void expiredEntryIsMiss() throws Exception {
        RecommendCache cache = new RecommendCache(10, 10);
        RecommendCache.BucketKey key = new RecommendCache.BucketKey("08", 320);
        cache.put(key, "k", List.of(item(1)), 30);
        Thread.sleep(60);

        assertThat(cache.get(key, "k")).isNull();
        assertThat(cache.stats().entries()).isZero();
        assertThat(cache.stats().misses()).isEqualTo(1);
    }

    @Test
    @DisplayName("单桶超过容量上限：先清过期，再淘汰最早到期的条目")
    void evictsWithinBucket() throws Exception {
        RecommendCache cache = new RecommendCache(2, 10);
        RecommendCache.BucketKey key = new RecommendCache.BucketKey("08", 320);
        cache.put(key, "a", List.of(item(1)), 10_000);
        cache.put(key, "b", List.of(item(2)), 50_000);
        Thread.sleep(30);
        cache.put(key, "c", List.of(item(3)), 20_000);

        RecommendCache.Stats stats = cache.stats();
        assertThat(stats.entries()).isEqualTo(2);
        assertThat(stats.evictions()).isEqualTo(1);
        // 最早到期的是 a（ttl 最短），被淘汰
        assertThat(cache.get(key, "a")).isNull();
        assertThat(cache.get(key, "b")).isNotNull();
        assertThat(cache.get(key, "c")).isNotNull();
    }

    @Test
    @DisplayName("桶数超过上限：淘汰最久未访问的桶，条目计数同步回收")
    void evictsOldestBucket() throws Exception {
        RecommendCache cache = new RecommendCache(10, 2);
        RecommendCache.BucketKey g08 = new RecommendCache.BucketKey("08", 320);
        RecommendCache.BucketKey g02 = new RecommendCache.BucketKey("02", 320);
        RecommendCache.BucketKey g12 = new RecommendCache.BucketKey("12", 320);
        cache.put(g08, "k1", List.of(item(1)), 60_000);
        Thread.sleep(20);
        cache.put(g02, "k2", List.of(item(2)), 60_000);
        Thread.sleep(20);
        // 访问 g08 使其成为最近访问，g02 变成最久未访问
        assertThat(cache.get(g08, "k1")).isNotNull();
        Thread.sleep(20);
        cache.put(g12, "k3", List.of(item(3)), 60_000);

        RecommendCache.Stats stats = cache.stats();
        assertThat(stats.buckets()).isEqualTo(2);
        assertThat(stats.entries()).isEqualTo(2);
        assertThat(cache.get(g02, "k2")).isNull();
        assertThat(cache.get(g08, "k1")).isNotNull();
        assertThat(cache.get(g12, "k3")).isNotNull();
    }

    @Test
    @DisplayName("clear 清空全部桶与条目，累计计数保留")
    void clearDropsAllBuckets() {
        RecommendCache cache = new RecommendCache(10, 10);
        cache.put(new RecommendCache.BucketKey("08", 320), "k1", List.of(item(1)), 60_000);
        cache.put(new RecommendCache.BucketKey("02", 300), "k2", List.of(item(2)), 60_000);
        assertThat(cache.stats().buckets()).isEqualTo(2);

        cache.clear();
        RecommendCache.Stats stats = cache.stats();
        assertThat(stats.buckets()).isZero();
        assertThat(stats.entries()).isZero();
        assertThat(stats.hits() + stats.misses()).isZero();
    }

    @Test
    @DisplayName("估算字节上限（审查 P2-15）：超出后按最早到期淘汰，字节统计回落到上限内")
    void evictsByByteBudget() {
        RecommendItem heavy = new RecommendItem(1L, "北京科技大学", "北京", "北京", "211", "理工",
                "081200", "计算机科学与技术", "408 计算机学科专业基础", "548 计算机综合（上机）", 45, 320, 3.0,
                0.7, 0.2, 0.8, 320, 65, "稳", null, null, false,
                List.of("录取梯度：…".repeat(40), "分数匹配：…".repeat(40), "科目一致性：…".repeat(40)));
        long oneWeight = RecommendCache.estimateBytes(List.of(heavy));
        assertThat(oneWeight).isGreaterThan(1000);
        // 上限约 2 条：写第 3 条时淘汰最早到期的条目
        RecommendCache cache = new RecommendCache(100, 10, oneWeight * 2 + 100);
        RecommendCache.BucketKey key = new RecommendCache.BucketKey("08", 320);
        cache.put(key, "a", List.of(heavy), 10_000);
        cache.put(key, "b", List.of(heavy), 50_000);
        assertThat(cache.stats().entries()).isEqualTo(2);
        cache.put(key, "c", List.of(heavy), 60_000);
        RecommendCache.Stats stats = cache.stats();
        assertThat(stats.entries()).isLessThanOrEqualTo(2);
        assertThat(stats.bytes()).isLessThanOrEqualTo(oneWeight * 2 + 100);
        assertThat(stats.evictions()).isEqualTo(1);
        assertThat(cache.get(key, "a")).isNull();
        assertThat(cache.get(key, "c")).isNotNull();
    }

    @Test
    @DisplayName("世代号（审查 P2-17）：clear 后携带旧世代号的写入被丢弃；clear 重置字节计数并累计清理次数")
    void staleGenerationWriteDiscarded() {
        RecommendCache cache = new RecommendCache(10, 10, 1024 * 1024);
        RecommendCache.BucketKey key = new RecommendCache.BucketKey("08", 320);
        long gen = cache.generation();
        cache.put(key, "k1", List.of(item(1)), 60_000, gen);
        assertThat(cache.stats().entries()).isEqualTo(1);

        cache.clear();
        long newGen = cache.generation();
        assertThat(newGen).isGreaterThan(gen);
        // 旧世代（清理前取得的世代号）写入被丢弃
        assertThat(cache.put(key, "k2", List.of(item(2)), 60_000, gen)).isFalse();
        assertThat(cache.stats().entries()).isZero();
        assertThat(cache.stats().bytes()).isZero();
        // 新世代写入成功
        assertThat(cache.put(key, "k3", List.of(item(1)), 60_000, newGen)).isTrue();
        assertThat(cache.stats().entries()).isEqualTo(1);
        assertThat(cache.stats().clears()).isEqualTo(1);
        assertThat(cache.stats().bytes()).isGreaterThan(0);
    }
}
