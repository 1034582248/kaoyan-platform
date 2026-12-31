package com.kaoyan.platform.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

/**
 * 建表与种子数据导入（院校 / 招生专业 / 历年录取 / 字典）。
 *
 * <p>为什么不交给 {@code spring.sql.init}：
 * <ul>
 *   <li>Spring Boot 默认会探测 classpath 下的 {@code schema.sql} / {@code data.sql} 并在每次启动时执行，
 *       而 data.sql 使用 H2 的 {@code MERGE INTO ... KEY(id)}（存在即 UPDATE），
 *       管理员在管理端对院校、招生、录取数据做的修改会在重启后被静默回滚；</li>
 *   <li>因此这里关闭 Spring 的 SQL 初始化（{@code spring.sql.init.mode=never}），
 *       由本类接管：schema.sql 幂等（CREATE TABLE / CREATE INDEX IF NOT EXISTS），每次启动执行；
 *       data.sql <b>只在空库首次启动时导入一次</b>，之后重启一律跳过。</li>
 * </ul>
 *
 * <p>MySQL profile 下 {@code kaoyan.seed.auto=false}：建表与种子都由 db/init-mysql.sql 负责。
 */
@Slf4j
@Component
@Order(1)
@RequiredArgsConstructor
public class SeedDataInitializer implements ApplicationRunner {

    /** 判定"库已初始化"的业务表：任一表非空即视为已导入过种子 */
    private static final String[] SEED_MARKER_TABLES = {"school_info", "sys_dict"};

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    @Value("${kaoyan.seed.auto:true}")
    private boolean autoInit;

    @Override
    public void run(ApplicationArguments args) {
        if (!autoInit) {
            log.info("已关闭启动期自动建表与种子导入（kaoyan.seed.auto=false），请使用 db/init-mysql.sql 初始化");
            return;
        }
        // 1) 建表：schema.sql 幂等，重复执行无副作用
        execute("schema.sql");
        // 2) 种子：仅空库首次启动导入，之后不再覆盖业务数据
        if (alreadySeeded()) {
            log.info("检测到库中已有业务数据，跳过种子数据导入（管理端修改不会被覆盖）");
            return;
        }
        execute("data.sql");
        log.info("空库首次启动：已导入种子数据（院校 / 招生专业 / 历年录取 / 字典）");
    }

    private void execute(String script) {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(new ClassPathResource(script));
        populator.setSqlScriptEncoding("UTF-8");
        populator.execute(dataSource);
    }

    private boolean alreadySeeded() {
        for (String table : SEED_MARKER_TABLES) {
            Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
            if (count != null && count > 0) {
                return true;
            }
        }
        return false;
    }
}
