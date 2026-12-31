package com.kaoyan.platform.security;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 当前登录用户（从 JWT 解析）
 */
@Data
@AllArgsConstructor
public class LoginUser {
    private Long userId;
    private String username;
    private String role;
}
