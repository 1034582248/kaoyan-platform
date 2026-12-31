package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.entity.SysUser;
import com.kaoyan.platform.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户管理（管理端）：查询、角色调整、重置密码。返回结果绝不包含密码字段。
 */
@Service
@RequiredArgsConstructor
public class UserAdminService {

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final DictLogService logService;

    public Map<String, Object> page(int pageNo, int pageSize, String keyword) {
        Page<SysUser> page = userMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<SysUser>()
                        .like(keyword != null && !keyword.isBlank(), SysUser::getUsername, keyword)
                        .orderByAsc(SysUser::getId));
        List<Map<String, Object>> records = new ArrayList<>();
        for (SysUser u : page.getRecords()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", u.getId());
            item.put("username", u.getUsername());
            item.put("nickname", u.getNickname());
            item.put("role", u.getRole());
            item.put("createTime", u.getCreateTime());
            records.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", page.getTotal());
        result.put("records", records);
        return result;
    }

    @Transactional
    public void updateRole(Long id, String role, String operator) {
        if (!"USER".equals(role) && !"ADMIN".equals(role)) {
            throw new BizException("角色只能是 USER 或 ADMIN");
        }
        SysUser user = userMapper.selectById(id);
        if (user == null) {
            throw new BizException("用户不存在");
        }
        if (user.getUsername().equals(operator) && !"ADMIN".equals(role)) {
            throw new BizException("不能取消当前登录管理员的管理员角色");
        }
        user.setRole(role);
        userMapper.updateById(user);
        logService.log(operator, "用户管理", "角色调整", "用户 " + user.getUsername() + " 角色调整为 " + role);
    }

    @Transactional
    public void resetPassword(Long id, String newPassword, String operator) {
        if (newPassword == null || newPassword.length() < 8) {
            throw new BizException("新密码长度至少 8 位");
        }
        SysUser user = userMapper.selectById(id);
        if (user == null) {
            throw new BizException("用户不存在");
        }
        user.setPassword(passwordEncoder.encode(newPassword));
        userMapper.updateById(user);
        logService.log(operator, "用户管理", "重置密码", "重置用户 " + user.getUsername() + " 的密码");
    }
}
