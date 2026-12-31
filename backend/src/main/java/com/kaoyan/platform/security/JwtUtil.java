package com.kaoyan.platform.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Locale;

/**
 * JWT 工具：签发与解析。
 * - 访问令牌（typ=access）用于接口鉴权，默认 2 小时；
 * - 刷新令牌（typ=refresh）仅可用于换取新的访问令牌，默认 7 天，不可直接访问业务接口。
 * 密钥必须来自配置/环境变量（KAOYAN_JWT_SECRET）：未配置、长度不足 32 字节、
 * 或仍是仓库里出现过的示例密钥时，启动直接失败（不再做"循环补齐"降级，也不再提供默认值）。
 */
@Slf4j
@Component
public class JwtUtil {

    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";

    /** 仓库/文档中出现过的示例密钥片段：命中即拒绝启动，防止示例值被直接用于部署 */
    private static final String[] FORBIDDEN_SECRET_MARKERS = {
            "please-override", "please-change-this", "changeme", "change-me"
    };

    @Value("${kaoyan.jwt.secret}")
    private String secret;

    @Value("${kaoyan.jwt.access-expire-hours:2}")
    private long accessExpireHours;

    @Value("${kaoyan.jwt.refresh-expire-days:7}")
    private long refreshExpireDays;

    private SecretKey key;

    @PostConstruct
    public void init() {
        byte[] bytes = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0) {
            throw new IllegalStateException(
                    "未配置 JWT 密钥：请设置环境变量 KAOYAN_JWT_SECRET（至少 32 字节的随机字符串）后重启");
        }
        if (bytes.length < 32) {
            throw new IllegalStateException(
                    "kaoyan.jwt.secret 长度不足 32 字节，请通过环境变量 KAOYAN_JWT_SECRET 配置足够强度的密钥");
        }
        String lower = secret.toLowerCase(Locale.ROOT);
        for (String marker : FORBIDDEN_SECRET_MARKERS) {
            if (lower.contains(marker)) {
                throw new IllegalStateException(
                        "kaoyan.jwt.secret 仍是仓库/文档中的示例密钥（含 \"" + marker + "\"），"
                                + "请通过环境变量 KAOYAN_JWT_SECRET 配置随机密钥后重启");
            }
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        log.info("JWT 初始化完成：访问令牌 {} 小时，刷新令牌 {} 天", accessExpireHours, refreshExpireDays);
    }

    public String generateAccess(Long userId, String username, String role) {
        return build(userId, username, role, TYPE_ACCESS, accessExpireHours * 3600_000L);
    }

    public String generateRefresh(Long userId, String username, String role) {
        return build(userId, username, role, TYPE_REFRESH, refreshExpireDays * 24 * 3600_000L);
    }

    private String build(Long userId, String username, String role, String type, long ttlMillis) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setSubject(username)
                .claim("uid", userId)
                .claim("role", role)
                .claim("typ", type)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + ttlMillis))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    /** 解析访问令牌；过期/篡改/类型不符均返回 null */
    public Claims parseAccess(String token) {
        return parse(token, TYPE_ACCESS);
    }

    /** 解析刷新令牌 */
    public Claims parseRefresh(String token) {
        return parse(token, TYPE_REFRESH);
    }

    private Claims parse(String token, String expectedType) {
        try {
            Claims claims = Jwts.parserBuilder().setSigningKey(key).build()
                    .parseClaimsJws(token).getBody();
            if (!expectedType.equals(claims.get("typ", String.class))) {
                return null;
            }
            return claims;
        } catch (Exception e) {
            return null;
        }
    }
}
