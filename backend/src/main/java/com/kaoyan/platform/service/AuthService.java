package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.entity.SysUser;
import com.kaoyan.platform.mapper.SysUserMapper;
import com.kaoyan.platform.security.JwtUtil;
import com.kaoyan.platform.security.LoginRateLimiter;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 注册 / 登录 / 令牌刷新 / 账号设置
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final LoginRateLimiter rateLimiter;

    @Transactional
    public Map<String, Object> register(String username, String password, String nickname) {
        Long count = userMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username));
        if (count > 0) {
            throw new BizException("用户名已存在");
        }
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(password));
        user.setNickname(nickname == null || nickname.isBlank() ? username : nickname);
        user.setRole("USER");
        user.setCreateTime(LocalDateTime.now());
        userMapper.insert(user);
        return issueTokens(user);
    }

    public Map<String, Object> login(String username, String password) {
        long locked = rateLimiter.lockedSeconds(username);
        if (locked > 0) {
            long minutes = (locked + 59) / 60;
            throw new BizException("密码错误次数过多，账号已锁定，请 " + minutes + " 分钟后再试");
        }
        SysUser user = userMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username));
        if (user == null || !passwordEncoder.matches(password, user.getPassword())) {
            rateLimiter.recordFailure(username);
            throw new BizException("用户名或密码错误");
        }
        rateLimiter.reset(username);
        return issueTokens(user);
    }

    /** 用刷新令牌换取新的访问令牌（同时轮换刷新令牌） */
    public Map<String, Object> refresh(String refreshToken) {
        Claims claims = jwtUtil.parseRefresh(refreshToken);
        if (claims == null) {
            throw new BizException("刷新令牌无效或已过期，请重新登录");
        }
        SysUser user = userMapper.selectById(claims.get("uid", Long.class));
        if (user == null) {
            throw new BizException("账号不存在，请重新登录");
        }
        return issueTokens(user);
    }

    public Map<String, Object> currentUser(Long userId) {
        SysUser user = requireUser(userId);
        return userInfo(user);
    }

    @Transactional
    public void changePassword(Long userId, String oldPassword, String newPassword) {
        SysUser user = requireUser(userId);
        if (!passwordEncoder.matches(oldPassword, user.getPassword())) {
            throw new BizException("原密码不正确");
        }
        if (passwordEncoder.matches(newPassword, user.getPassword())) {
            throw new BizException("新密码不能与原密码相同");
        }
        user.setPassword(passwordEncoder.encode(newPassword));
        userMapper.updateById(user);
        rateLimiter.reset(user.getUsername());
    }

    @Transactional
    public Map<String, Object> updateProfile(Long userId, String nickname) {
        SysUser user = requireUser(userId);
        user.setNickname(nickname == null || nickname.isBlank() ? user.getUsername() : nickname);
        userMapper.updateById(user);
        return userInfo(user);
    }

    private SysUser requireUser(Long userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException("账号不存在，请重新登录");
        }
        return user;
    }

    private Map<String, Object> issueTokens(SysUser user) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", jwtUtil.generateAccess(user.getId(), user.getUsername(), user.getRole()));
        result.put("refreshToken", jwtUtil.generateRefresh(user.getId(), user.getUsername(), user.getRole()));
        result.put("user", userInfo(user));
        return result;
    }

    private Map<String, Object> userInfo(SysUser user) {
        Map<String, Object> userInfo = new LinkedHashMap<>();
        userInfo.put("id", user.getId());
        userInfo.put("username", user.getUsername());
        userInfo.put("nickname", user.getNickname());
        userInfo.put("role", user.getRole());
        return userInfo;
    }
}
