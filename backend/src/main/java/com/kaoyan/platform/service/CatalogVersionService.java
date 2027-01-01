package com.kaoyan.platform.service;

import com.kaoyan.platform.mapper.AdmissionDataMapper;
import com.kaoyan.platform.mapper.MajorEnrollmentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 统一目录版本服务（审查 P2-7 / P2-16）。
 *
 * <p>专业字典快照（{@link MajorDictService}）与推荐结果缓存（{@code RecommendService}）都以本服务的版本为失效依据，
 * 不再各自维护一套口径。版本由两部分组成：</p>
 * <ul>
 *   <li><b>epoch</b>：{@code catalog_version} 单行表的递增版本号。管理端招生/录取/院校数据的新增、修改、删除、
 *       Excel 导入后调用 {@link #bump(String)} 显式递增——因此 <b>UPDATE / DELETE</b>（如改名、删除最后一行、
 *       同年补录）也能即时失效缓存，而不只是看 {@code MAX(year)} / {@code MAX(id)}；</li>
 *   <li><b>DB 派生部分</b>：{@code (major_enrollment.MAX(year), major_enrollment.MAX(id), admission_data.MAX(id))}，
 *       作为兜底捕获绕过应用直接写库的新增行（批量 SQL 导入未 bump 时也能在下一个校验周期内失效）。</li>
 * </ul>
 *
 * <p>读取侧按 {@code kaoyan.recommend.catalog-check-seconds} 节流数据库查询（默认 60s）；但 epoch 的显式 bump
 * 立即生效（内存值即时更新），无需等待下一个校验周期。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CatalogVersionService {

    private final JdbcTemplate jdbcTemplate;
    private final MajorEnrollmentMapper enrollmentMapper;
    private final AdmissionDataMapper admissionMapper;

    private final AtomicLong epoch = new AtomicLong(-1);
    private final AtomicLong lastBumpAt = new AtomicLong(0);
    private volatile Version cachedVersion;
    private volatile long dbCheckedAt;

    /** 目录版本快照：epoch 为显式写入版本号，其余为数据库派生兜底信号 */
    public record Version(long epoch, Integer year, long enrollmentMaxId, long admissionMaxId) {
    }

    /**
     * 当前目录版本。
     *
     * @param throttleMillis 数据库派生部分的校验节流（毫秒），<=0 表示每次都查库
     */
    public Version current(long throttleMillis) {
        long e = epoch();
        long now = System.currentTimeMillis();
        Version v = cachedVersion;
        if (v != null && v.epoch() == e && throttleMillis > 0 && now - dbCheckedAt < throttleMillis) {
            return v;
        }
        synchronized (this) {
            now = System.currentTimeMillis();
            if (cachedVersion != null && cachedVersion.epoch() == e && throttleMillis > 0
                    && now - dbCheckedAt < throttleMillis) {
                return cachedVersion;
            }
            long dbEpoch = loadEpoch();
            if (dbEpoch != e) {
                // 其它实例/手工 SQL 递增过版本号：同步到内存
                epoch.set(dbEpoch);
                e = dbEpoch;
            }
            Version fresh = new Version(e, enrollmentMapper.latestCatalogYear(),
                    enrollmentMapper.maxEnrollmentId(), admissionMapper.maxAdmissionId());
            cachedVersion = fresh;
            dbCheckedAt = now;
            return fresh;
        }
    }

    /**
     * 显式递增目录版本号：招生、录取、院校数据（含其专业/层次/地区等影响推荐与字典的字段）写入后调用。
     * 本方法不会抛异常影响主业务：数据库更新失败时以内存计数兜底（至少本进程内失效）。
     */
    public long bump(String reason) {
        long v;
        try {
            jdbcTemplate.update("UPDATE catalog_version SET version = version + 1 WHERE id = 1");
            v = loadEpoch();
        } catch (Exception ex) {
            log.warn("目录版本号递增失败，按内存版本兜底：{}", ex.getMessage());
            v = Math.max(0, epoch.get()) + 1;
        }
        long prev = epoch.getAndSet(v);
        if (prev != v) {
            log.info("目录版本号由 {} 递增为 {}（原因：{}）", prev < 0 ? "?" : prev, v, reason);
        }
        return v;
    }

    /**
     * 节流 bump：距上次节流 bump 不足 {@code minIntervalMillis} 时直接跳过（返回 false），否则执行一次 {@link #bump(String)}。
     * 用于用户行为（收藏）这类高频但不要求即时全局失效的场景。
     */
    public boolean bumpThrottled(String reason, long minIntervalMillis) {
        long now = System.currentTimeMillis();
        long last = lastBumpAt.get();
        if (minIntervalMillis > 0 && now - last < minIntervalMillis) {
            return false;
        }
        if (!lastBumpAt.compareAndSet(last, now)) {
            return false;
        }
        bump(reason);
        return true;
    }

    /** 当前内存中的版本号（不查库） */
    public long epoch() {
        long e = epoch.get();
        if (e >= 0) {
            return e;
        }
        synchronized (this) {
            if (epoch.get() < 0) {
                epoch.set(loadEpoch());
            }
            return epoch.get();
        }
    }

    private long loadEpoch() {
        try {
            Long v = jdbcTemplate.queryForObject("SELECT version FROM catalog_version WHERE id = 1", Long.class);
            return v == null ? 0 : v;
        } catch (Exception ex) {
            return 0;
        }
    }
}
