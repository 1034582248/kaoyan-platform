package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.kaoyan.platform.entity.SchoolInfo;
import com.kaoyan.platform.entity.UserBehavior;
import com.kaoyan.platform.mapper.SchoolInfoMapper;
import com.kaoyan.platform.mapper.SysUserMapper;
import com.kaoyan.platform.mapper.UserBehaviorMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 用户行为：浏览记录、收藏（toggle）、行为历史。
 * - (user_id, school_id, behavior_type) 唯一（uk_behavior_user_school_type）：浏览/对比 upsert 单行，收藏 toggle 原子化；
 * - 收藏状态支持批量查询，避免列表页 N+1。
 */
@Service
public class BehaviorService {

    private final UserBehaviorMapper behaviorMapper;
    private final SchoolInfoMapper schoolMapper;
    private final SysUserMapper userMapper;
    private final CatalogVersionService catalogVersionService;

    /**
     * 行为写入专用事务模板：显式 READ COMMITTED。
     * 原因（2027-01-01 多实例 + 多用户同校实测）：REPEATABLE READ 下唯一键等值未命中的 DELETE/UPDATE 会持有
     * gap 锁，不同用户的 key 若落在唯一索引同一个 gap，各自 INSERT 时仍会互相等待而死锁（实测 8 用户×2 并发
     * 1600 次请求 523 次 1213）；READ COMMITTED 下唯一键等值未命中不加 gap 锁，配合 sys_user 行锁才彻底消除死锁。
     * 本类事务只写单行行为记录，不依赖可重复读快照。
     */
    private final TransactionTemplate writeTxTemplate;

    public BehaviorService(UserBehaviorMapper behaviorMapper, SchoolInfoMapper schoolMapper,
                           SysUserMapper userMapper, CatalogVersionService catalogVersionService,
                           PlatformTransactionManager transactionManager) {
        this.behaviorMapper = behaviorMapper;
        this.schoolMapper = schoolMapper;
        this.userMapper = userMapper;
        this.catalogVersionService = catalogVersionService;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.writeTxTemplate = template;
    }

    /** 收藏变更触发推荐缓存失效的最小间隔：避免高频收藏把推荐缓存整体清空，同时保证全局行为变化最多 60s 内生效 */
    private static final long FAVORITE_BUMP_INTERVAL_MILLIS = 60_000L;

    /**
     * 行为写入按键分段锁（2 的幂，固定数组避免按用户×院校无限增长）：
     * 同一 (userId, schoolId) 的 toggle/record 在进程内串行执行。
     * 原因（2027-01-01 MySQL 8 并发实测）：并发 DELETE + INSERT 同一 (user_id, school_id, behavior_type) 时，
     * MySQL 在唯一索引同一 gap 上做 duplicate-check 会各自持有 S gap 锁再请求 insert intention，互相等待而死锁
     * （32 并发同点 1064 次请求出现 184 次 1213 死锁 500）；按键串行后同键不再并发写，死锁与重复行均消失。
     */
    private static final int LOCK_STRIPES = 256;

    /** 跨实例兜底重试次数：记录锁串行后同键不再并发写，仅在异常锁冲突（跨用户 gap 冲突/超时）时兜底；每次重试开启新事务 */
    private static final int WRITE_MAX_ATTEMPTS = 3;

    private final ReentrantLock[] keyLocks = new ReentrantLock[LOCK_STRIPES];

    {
        for (int i = 0; i < LOCK_STRIPES; i++) {
            keyLocks[i] = new ReentrantLock();
        }
    }

    /**
     * 记录浏览/对比行为：同一用户对同一院校同一行为只保留一行（最新时间）。
     * 先按唯一键刷新 time；不存在再插入，并发首次写入撞唯一键时回退为刷新，保证不会产生重复行。
     * 浏览历史本就按院校去重展示最近一次（见 {@link #history}），由「30 分钟内更新、超时新增」改为单行 upsert 后对外语义不变。
     */
    public void record(Long userId, Long schoolId, int type) {
        if (userId == null) {
            return;
        }
        ReentrantLock lock = lockFor(userId, schoolId);
        lock.lock();
        try {
            retryOnLockConflict(() -> writeTxTemplate.execute(status -> {
                lockUserRow(userId);
                upsertBehavior(userId, schoolId, type);
                return Boolean.TRUE;
            }));
        } finally {
            lock.unlock();
        }
    }

    /**
     * 跨实例串行化同一用户的收藏/浏览写入：事务内对 sys_user 主键行加 {@code FOR UPDATE} 记录锁。
     * 行必然存在且为主键等值命中，只加记录锁不涉及 gap 锁；同一用户的行为写入跨实例互斥后，
     * 同一唯一键上不再出现并发 DELETE+INSERT。跨用户的 gap 冲突由事务的 READ COMMITTED 隔离级别消除
     * （两者合起来才根治：只加行锁时 8 用户同校并发实测仍有 523 次 1213 死锁）。
     */
    private void lockUserRow(Long userId) {
        userMapper.lockById(userId);
    }

    private void upsertBehavior(Long userId, Long schoolId, int type) {
        LocalDateTime now = LocalDateTime.now();
        if (touch(userId, schoolId, type, now)) {
            return;
        }
        UserBehavior b = new UserBehavior();
        b.setUserId(userId);
        b.setSchoolId(schoolId);
        b.setBehaviorType(type);
        b.setCreateTime(now);
        try {
            behaviorMapper.insert(b);
        } catch (DuplicateKeyException e) {
            // 并发下另一请求已写入同一 (user, school, type)：刷新时间为本次时间即可
            touch(userId, schoolId, type, now);
        }
    }

    /** 按唯一键刷新行为时间，返回是否命中已有行 */
    private boolean touch(Long userId, Long schoolId, int type, LocalDateTime time) {
        return behaviorMapper.update(null, new LambdaUpdateWrapper<UserBehavior>()
                .eq(UserBehavior::getUserId, userId)
                .eq(UserBehavior::getSchoolId, schoolId)
                .eq(UserBehavior::getBehaviorType, type)
                .set(UserBehavior::getCreateTime, time)) > 0;
    }

    /**
     * 收藏 toggle：已收藏则取消，返回最新收藏状态。
     *
     * <p>原子写法（依赖唯一索引 uk_behavior_user_school_type）：先按唯一键直接 DELETE，删到行说明原已收藏 → 返回 false；
     * 删不到则插入，若并发下另一请求刚刚插入同一收藏而撞唯一键（DuplicateKeyException），视为已收藏返回 true。
     * 旧实现 selectOne 后再 insert 在并发双点同一院校时会插入两行重复收藏；新写法由「同键进程内串行锁 + 唯一键兜底」
     * 保证任意并发交错下都不会出现重复行；同键并发写被串行化后也消除了 MySQL 唯一索引 gap 上的并发插入死锁。</p>
     */
    public boolean toggleFavorite(Long userId, Long schoolId) {
        ReentrantLock lock = lockFor(userId, schoolId);
        boolean result;
        lock.lock();
        try {
            result = retryOnLockConflict(() -> writeTxTemplate.execute(status -> {
                lockUserRow(userId);
                return deleteThenInsertFavorite(userId, schoolId);
            }));
        } finally {
            lock.unlock();
        }
        // 全体用户收藏参与推荐 ItemCF：节流 bump 目录版本，使其它用户的推荐缓存最多 60s 内感知行为变化；
        // 本人推荐结果由缓存 key 中的收藏指纹即时区分。
        catalogVersionService.bumpThrottled("用户收藏变更", FAVORITE_BUMP_INTERVAL_MILLIS);
        return result;
    }

    private boolean deleteThenInsertFavorite(Long userId, Long schoolId) {
        int deleted = behaviorMapper.delete(new LambdaQueryWrapper<UserBehavior>()
                .eq(UserBehavior::getUserId, userId)
                .eq(UserBehavior::getSchoolId, schoolId)
                .eq(UserBehavior::getBehaviorType, UserBehavior.TYPE_FAVORITE));
        if (deleted > 0) {
            return false;
        }
        UserBehavior b = new UserBehavior();
        b.setUserId(userId);
        b.setSchoolId(schoolId);
        b.setBehaviorType(UserBehavior.TYPE_FAVORITE);
        b.setCreateTime(LocalDateTime.now());
        try {
            behaviorMapper.insert(b);
            return true;
        } catch (DuplicateKeyException e) {
            // 并发下另一请求已收藏同一院校：本次视为已收藏，不重复插入
            return true;
        }
    }

    /** (userId, schoolId) 哈希到固定分段锁（同一键必同锁，不同键冲突概率 1/256） */
    private ReentrantLock lockFor(Long userId, Long schoolId) {
        long h = userId * 31L + schoolId;
        return keyLocks[(int) ((h ^ (h >>> 32)) & (LOCK_STRIPES - 1))];
    }

    /** 多实例并发写同键偶发死锁（1213）或锁等待超时时的有限重试；每次重试间隔 10/20ms */
    private <T> T retryOnLockConflict(Supplier<T> action) {
        for (int attempt = 1; ; attempt++) {
            try {
                return action.get();
            } catch (PessimisticLockingFailureException e) {
                if (attempt >= WRITE_MAX_ATTEMPTS) {
                    throw e;
                }
                try {
                    Thread.sleep(10L * attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** 批量查询收藏状态（一次 SQL，避免列表页逐行查询） */
    public Set<Long> favoriteSchoolIds(Long userId, List<Long> schoolIds) {
        if (userId == null || schoolIds == null || schoolIds.isEmpty()) {
            return Collections.emptySet();
        }
        return behaviorMapper.selectList(new LambdaQueryWrapper<UserBehavior>()
                        .eq(UserBehavior::getUserId, userId)
                        .eq(UserBehavior::getBehaviorType, UserBehavior.TYPE_FAVORITE)
                        .in(UserBehavior::getSchoolId, schoolIds))
                .stream().map(UserBehavior::getSchoolId).collect(Collectors.toCollection(HashSet::new));
    }

    public boolean isFavorite(Long userId, Long schoolId) {
        return favoriteSchoolIds(userId, List.of(schoolId)).contains(schoolId);
    }

    /** 我的收藏（按时间倒序，含院校信息） */
    public List<Map<String, Object>> favorites(Long userId) {
        List<UserBehavior> list = behaviorMapper.selectList(new LambdaQueryWrapper<UserBehavior>()
                .eq(UserBehavior::getUserId, userId)
                .eq(UserBehavior::getBehaviorType, UserBehavior.TYPE_FAVORITE)
                .orderByDesc(UserBehavior::getCreateTime));
        return toSchoolView(list);
    }

    /** 浏览历史（按时间倒序，同一院校保留最近一次；SQL 侧限制条数避免全量加载） */
    public List<Map<String, Object>> history(Long userId, int limit) {
        List<UserBehavior> list = behaviorMapper.selectList(new LambdaQueryWrapper<UserBehavior>()
                .eq(UserBehavior::getUserId, userId)
                .eq(UserBehavior::getBehaviorType, UserBehavior.TYPE_VIEW)
                .orderByDesc(UserBehavior::getCreateTime)
                .last("LIMIT " + Math.max(1, Math.min(limit, 200))));
        Set<Long> seen = new HashSet<>();
        List<UserBehavior> dedup = new ArrayList<>();
        for (UserBehavior b : list) {
            if (seen.add(b.getSchoolId())) {
                dedup.add(b);
            }
        }
        return toSchoolView(dedup);
    }

    private List<Map<String, Object>> toSchoolView(List<UserBehavior> behaviors) {
        if (behaviors.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> ids = behaviors.stream().map(UserBehavior::getSchoolId).distinct().collect(Collectors.toList());
        Map<Long, SchoolInfo> schoolMap = schoolMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(SchoolInfo::getId, s -> s));
        List<Map<String, Object>> result = new ArrayList<>();
        for (UserBehavior b : behaviors) {
            SchoolInfo s = schoolMap.get(b.getSchoolId());
            if (s == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("behaviorId", b.getId());
            item.put("schoolId", s.getId());
            item.put("name", s.getName());
            item.put("province", s.getProvince());
            item.put("city", s.getCity());
            item.put("level", s.getLevel());
            item.put("type", s.getType());
            item.put("time", b.getCreateTime());
            result.add(item);
        }
        return result;
    }
}
