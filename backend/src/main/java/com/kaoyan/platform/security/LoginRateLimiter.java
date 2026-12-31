package com.kaoyan.platform.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 登录失败限制（内存实现，单实例适用；多实例部署请替换为 Redis 实现）。
 * 同一账号连续失败达到阈值后锁定一段时间，登录成功后清空计数。
 */
@Component
public class LoginRateLimiter {

    @Value("${kaoyan.security.login-max-fail:5}")
    private int maxFail;

    @Value("${kaoyan.security.login-lock-minutes:10}")
    private long lockMinutes;

    private final Map<String, Attempt> attempts = new ConcurrentHashMap<>();

    /** 若处于锁定期，返回剩余秒数；否则返回 0 */
    public long lockedSeconds(String username) {
        Attempt a = attempts.get(username);
        if (a == null || a.lockedUntil == null) {
            return 0;
        }
        long remain = a.lockedUntil - Instant.now().getEpochSecond();
        if (remain <= 0) {
            attempts.remove(username);
            return 0;
        }
        return remain;
    }

    public void recordFailure(String username) {
        attempts.compute(username, (k, a) -> {
            int fails = (a == null ? 0 : a.fails) + 1;
            Long lockedUntil = fails >= maxFail
                    ? Instant.now().getEpochSecond() + lockMinutes * 60
                    : null;
            return new Attempt(fails, lockedUntil);
        });
    }

    public void reset(String username) {
        attempts.remove(username);
    }

    public int maxFail() {
        return maxFail;
    }

    private record Attempt(int fails, Long lockedUntil) {
    }
}
