package com.kaoyan.platform.config;

import com.kaoyan.platform.entity.SysUser;
import com.kaoyan.platform.entity.UserBehavior;
import com.kaoyan.platform.entity.UserIntent;
import com.kaoyan.platform.mapper.SysUserMapper;
import com.kaoyan.platform.mapper.UserBehaviorMapper;
import com.kaoyan.platform.mapper.UserIntentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 初始数据：管理员 admin、演示用户 demo，以及若干带收藏行为与报考意向的示例用户
 * （用于让协同过滤与离线评测有真实的行为数据；仅在用户表为空时创建，幂等）。
 *
 * <p>密码不再硬编码：管理员密码取自 {@code kaoyan.admin.password}（环境变量 KAOYAN_ADMIN_PASSWORD），
 * 演示账号密码取自 {@code kaoyan.demo.password}（KAOYAN_DEMO_PASSWORD）。未配置时随机生成，
 * 并只在本次启动日志中打印一次——避免出现"代码里写着 admin/123456"却对外宣称有密码复杂度校验的矛盾。
 * 随机密码的演示账号可由管理员在"用户管理"中重置。
 *
 * <p>执行顺序在 {@link SeedDataInitializer} 之后（种子院校数据先入库）。
 */
@Slf4j
@Component
@Order(2)
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {

    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz";
    private static final String DIGITS = "23456789";

    private final SysUserMapper userMapper;
    private final UserBehaviorMapper behaviorMapper;
    private final UserIntentMapper intentMapper;
    private final PasswordEncoder passwordEncoder;

    @Value("${kaoyan.admin.password:}")
    private String adminPassword;

    @Value("${kaoyan.demo.password:}")
    private String demoPassword;

    /** 本次启动随机生成的初始密码，仅用于打印一次启动日志 */
    private final List<String> generatedAccounts = new ArrayList<>();
    private final SecureRandom random = new SecureRandom();

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (userMapper.selectCount(null) > 0) {
            return;
        }
        createUser("admin", resolvePassword("admin（管理员）", adminPassword), "系统管理员", "ADMIN");
        Long demoId = createUser("demo", resolvePassword("demo（演示用户）", demoPassword), "演示用户", "USER");
        seed(demoId, List.of(1L, 2L, 11L), "081200", "计算机科学与技术", 320, "北京", "211",
                "408 计算机学科专业基础");

        // 示例用户：不同地区与层次偏好，形成收藏共现关系
        seedUser("stu1", "张同学", List.of(1L, 2L, 3L, 4L), 335, "北京", "985");
        seedUser("stu2", "李同学", List.of(1L, 2L, 11L, 12L), 305, "北京", "211");
        seedUser("stu3", "王同学", List.of(5L, 6L, 7L, 8L), 340, "江苏", "985");
        seedUser("stu4", "赵同学", List.of(9L, 10L, 11L, 14L), 350, "浙江", "985");
        seedUser("stu5", "陈同学", List.of(1L, 4L, 13L, 14L), 315, "四川", "211");

        if (generatedAccounts.isEmpty()) {
            log.info("初始账号已创建：admin（管理员）与 demo/stu1~stu5（示例用户），密码来自环境变量配置");
        } else {
            log.warn("初始账号已创建。以下随机密码仅在本次启动日志中打印一次，请登录后立即修改：");
            generatedAccounts.forEach(line -> log.warn("  {}", line));
        }
    }

    private void seedUser(String username, String nickname, List<Long> favorites,
                          int score, String region, String level) {
        Long userId = createUser(username, resolvePassword(username + "（示例用户）", demoPassword), nickname, "USER");
        seed(userId, favorites, "081200", "计算机科学与技术", score, region, level,
                "408 计算机学科专业基础");
    }

    /** 优先使用配置密码（校验复杂度口径与注册/改密一致），未配置则随机生成 */
    private String resolvePassword(String label, String configured) {
        if (configured != null && !configured.isBlank()) {
            assertStrongEnough(label, configured);
            return configured;
        }
        String generated = randomPassword();
        generatedAccounts.add(label + " 密码：" + generated);
        return generated;
    }

    private void assertStrongEnough(String label, String password) {
        boolean ok = password.length() >= 8 && password.length() <= 30
                && password.matches(".*[A-Za-z].*") && password.matches(".*\\d.*");
        if (!ok) {
            throw new IllegalStateException(label + " 的初始密码不符合要求：需 8-30 位且同时包含字母与数字"
                    + "（与注册/修改密码的校验口径一致），请检查环境变量配置");
        }
    }

    private String randomPassword() {
        String all = LETTERS + DIGITS;
        char[] pwd = new char[12];
        pwd[0] = LETTERS.charAt(random.nextInt(LETTERS.length()));
        pwd[1] = DIGITS.charAt(random.nextInt(DIGITS.length()));
        for (int i = 2; i < pwd.length; i++) {
            pwd[i] = all.charAt(random.nextInt(all.length()));
        }
        for (int i = pwd.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            char tmp = pwd[i];
            pwd[i] = pwd[j];
            pwd[j] = tmp;
        }
        return new String(pwd);
    }

    private Long createUser(String username, String password, String nickname, String role) {
        SysUser u = new SysUser();
        u.setUsername(username);
        u.setPassword(passwordEncoder.encode(password));
        u.setNickname(nickname);
        u.setRole(role);
        u.setCreateTime(LocalDateTime.now());
        userMapper.insert(u);
        return u.getId();
    }

    private void seed(Long userId, List<Long> schoolIds, String majorCode, String majorName,
                      int predictScore, String region, String level, String expectExam) {
        for (Long schoolId : schoolIds) {
            UserBehavior b = new UserBehavior();
            b.setUserId(userId);
            b.setSchoolId(schoolId);
            b.setBehaviorType(UserBehavior.TYPE_FAVORITE);
            b.setCreateTime(LocalDateTime.now());
            behaviorMapper.insert(b);
        }
        UserIntent intent = new UserIntent();
        intent.setUserId(userId);
        intent.setMajorCode(majorCode);
        intent.setMajorName(majorName);
        intent.setUndergradSchool("示例本科院校");
        intent.setPredictScore(predictScore);
        intent.setTargetRegion(region);
        intent.setPreferLevel(level);
        intent.setExpectExam(expectExam);
        intent.setCreateTime(LocalDateTime.now());
        intent.setUpdateTime(LocalDateTime.now());
        intentMapper.insert(intent);
    }
}
