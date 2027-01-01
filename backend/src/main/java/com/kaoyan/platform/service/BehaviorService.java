package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kaoyan.platform.entity.SchoolInfo;
import com.kaoyan.platform.entity.UserBehavior;
import com.kaoyan.platform.mapper.SchoolInfoMapper;
import com.kaoyan.platform.mapper.UserBehaviorMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 用户行为：浏览记录、收藏（toggle）、行为历史。
 * - 浏览记录做去重限频：同一用户对同一院校 30 分钟内只记一条（更新而不是新增）；
 * - 收藏状态支持批量查询，避免列表页 N+1。
 */
@Service
@RequiredArgsConstructor
public class BehaviorService {

    /** 同一院校浏览记录的最小间隔 */
    private static final Duration VIEW_DEDUP = Duration.ofMinutes(30);

    private final UserBehaviorMapper behaviorMapper;
    private final SchoolInfoMapper schoolMapper;
    private final CatalogVersionService catalogVersionService;

    /** 收藏变更触发推荐缓存失效的最小间隔：避免高频收藏把推荐缓存整体清空，同时保证全局行为变化最多 60s 内生效 */
    private static final long FAVORITE_BUMP_INTERVAL_MILLIS = 60_000L;

    /** 记录浏览/对比行为（浏览做去重限频） */
    public void record(Long userId, Long schoolId, int type) {
        if (userId == null) {
            return;
        }
        if (type == UserBehavior.TYPE_VIEW) {
            UserBehavior last = behaviorMapper.selectOne(new LambdaQueryWrapper<UserBehavior>()
                    .eq(UserBehavior::getUserId, userId)
                    .eq(UserBehavior::getSchoolId, schoolId)
                    .eq(UserBehavior::getBehaviorType, UserBehavior.TYPE_VIEW)
                    .orderByDesc(UserBehavior::getCreateTime)
                    .last("LIMIT 1"));
            if (last != null && last.getCreateTime() != null
                    && Duration.between(last.getCreateTime(), LocalDateTime.now()).compareTo(VIEW_DEDUP) < 0) {
                // 30 分钟内重复浏览：只刷新时间，不新增记录
                last.setCreateTime(LocalDateTime.now());
                behaviorMapper.updateById(last);
                return;
            }
        }
        UserBehavior b = new UserBehavior();
        b.setUserId(userId);
        b.setSchoolId(schoolId);
        b.setBehaviorType(type);
        b.setCreateTime(LocalDateTime.now());
        behaviorMapper.insert(b);
    }

    /** 收藏 toggle：已收藏则取消，返回最新收藏状态 */
    public boolean toggleFavorite(Long userId, Long schoolId) {
        UserBehavior exist = behaviorMapper.selectOne(new LambdaQueryWrapper<UserBehavior>()
                .eq(UserBehavior::getUserId, userId)
                .eq(UserBehavior::getSchoolId, schoolId)
                .eq(UserBehavior::getBehaviorType, UserBehavior.TYPE_FAVORITE)
                .last("LIMIT 1"));
        boolean result;
        if (exist != null) {
            behaviorMapper.deleteById(exist.getId());
            result = false;
        } else {
            UserBehavior b = new UserBehavior();
            b.setUserId(userId);
            b.setSchoolId(schoolId);
            b.setBehaviorType(UserBehavior.TYPE_FAVORITE);
            b.setCreateTime(LocalDateTime.now());
            behaviorMapper.insert(b);
            result = true;
        }
        // 全体用户收藏参与推荐 ItemCF：节流 bump 目录版本，使其它用户的推荐缓存最多 60s 内感知行为变化；
        // 本人推荐结果由缓存 key 中的收藏指纹即时区分。
        catalogVersionService.bumpThrottled("用户收藏变更", FAVORITE_BUMP_INTERVAL_MILLIS);
        return result;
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
