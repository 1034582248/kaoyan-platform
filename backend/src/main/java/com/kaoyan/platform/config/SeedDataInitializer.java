package com.kaoyan.platform.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 建表与种子数据导入（基础种子 / 业务种子分离 + 版本化迁移）。
 *
 * <p>为什么不交给 {@code spring.sql.init}：默认会探测 classpath 下的 {@code schema.sql} / {@code data.sql}
 * 并在每次启动时执行，而种子使用 H2 的 {@code MERGE INTO ... KEY(id)}（存在即 UPDATE），
 * 管理员在管理端的修改会被静默回滚。因此这里关闭 Spring 的 SQL 初始化（{@code spring.sql.init.mode=never}），
 * 由本类接管启动流程：</p>
 * <ol>
 *   <li>{@code schema.sql}：幂等 DDL，每次启动执行；</li>
 *   <li>{@code seed-base.sql}：<b>基础种子</b>（字典 / 系统配置），每次启动按文件头 {@code seed-version} 判断，
 *       版本变化才重放（MERGE 幂等）——保证存量库能拿到新增字典，又不会覆盖业务数据；</li>
 *   <li>{@code seed-biz.sql}：<b>业务种子</b>（院校 / 招生 / 录取 / 资讯），仅在业务表（院校、招生、录取）
 *       <b>全部为空</b>且 {@code sys_meta.seed.biz.initialized} 未置位时导入一次；之后重启一律跳过；</li>
 *   <li>{@code migrations/V*.sql}：一次性数据校正/增量补齐迁移，按版本执行一次并记录在 {@code sys_migration}。</li>
 * </ol>
 *
 * <p>MySQL profile 下 {@code kaoyan.seed.auto=false}：建表、种子与迁移都由 {@code db/init-mysql.sql} 负责。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SeedDataInitializer implements InitializingBean {

    /** 判定「已有业务数据」的表：全部为空才导入 seed-biz.sql（只写字典不会让业务种子被跳过） */
    private static final String[] BIZ_TABLES = {"school_info", "major_enrollment", "admission_data"};

    public static final String META_BASE_VERSION = "seed.base.version";
    public static final String META_BIZ_INITIALIZED = "seed.biz.initialized";

    private static final Pattern SEED_VERSION = Pattern.compile("seed-version:\\s*(\\S+)");

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;
    private final MigrationRunner migrationRunner;

    @Value("${kaoyan.seed.auto:true}")
    private boolean autoInit;

    /**
     * 在 Bean 初始化阶段执行（早于 Web 容器开始接收请求）：大库上 schema 补列/索引重建与数据迁移可能耗时数秒，
     * 若放在 ApplicationRunner 中，这段时间内到达的请求会与迁移争用表锁并失败。
     */
    @Override
    public void afterPropertiesSet() {
        if (!autoInit) {
            log.info("已关闭启动期自动建表与种子导入（kaoyan.seed.auto=false），请使用 db/init-mysql.sql 初始化/迁移");
            return;
        }
        // 1) 建表：schema.sql 幂等（最终态 DDL + 幂等补列，不含业务 UPDATE），重复执行无副作用
        executeClasspathScript("schema.sql");
        ensureSystemRows();
        // 2) 基础种子：按版本重放（字典类，幂等）
        applyBaseSeed();
        // 3) 业务种子：仅空库首次导入
        applyBizSeed();
        // 4) 版本化迁移（业务数据校正，一次性）
        migrationRunner.runPending();
    }

    private void ensureSystemRows() {
        Long cnt = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM catalog_version WHERE id = 1", Long.class);
        if (cnt == null || cnt == 0) {
            jdbcTemplate.update("INSERT INTO catalog_version (id, version) VALUES (1, 0)");
        }
    }

    private void applyBaseSeed() {
        String script = readScript("seed-base.sql");
        String version = parseSeedVersion(script);
        String applied = metaGet(META_BASE_VERSION);
        if (version.equals(applied)) {
            log.debug("基础种子版本未变化（{}），跳过", version);
            return;
        }
        executeScriptText(script);
        metaPut(META_BASE_VERSION, version);
        log.info("基础种子已按版本 {} 幂等执行（字典 / 系统配置）", version);
    }

    private void applyBizSeed() {
        if ("1".equals(metaGet(META_BIZ_INITIALIZED))) {
            log.info("业务种子已初始化（sys_meta.{}），跳过导入（管理端修改不会被覆盖）", META_BIZ_INITIALIZED);
            return;
        }
        if (hasBizData()) {
            // 存量库（升级前的老库）：业务表已有数据但没有标记，直接补记标记，避免被 seed-biz 覆盖
            metaPut(META_BIZ_INITIALIZED, "1");
            log.info("检测到库中已有业务数据（院校 / 招生 / 录取），跳过业务种子导入并记录初始化标记");
            return;
        }
        executeScriptText(readScript("seed-biz.sql"));
        metaPut(META_BIZ_INITIALIZED, "1");
        log.info("空库首次启动：已导入业务种子数据（院校 / 招生专业 / 历年录取 / 资讯）");
    }

    /** 业务表是否已有数据：任一业务表非空即视为已初始化（只预置字典不影响业务种子导入） */
    private boolean hasBizData() {
        for (String table : BIZ_TABLES) {
            Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
            if (count != null && count > 0) {
                return true;
            }
        }
        return false;
    }

    private String parseSeedVersion(String script) {
        Matcher m = SEED_VERSION.matcher(script);
        return m.find() ? m.group(1) : "0";
    }

    private String readScript(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取脚本失败：" + path, e);
        }
    }

    private void executeClasspathScript(String path) {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(new ClassPathResource(path));
        populator.setSqlScriptEncoding("UTF-8");
        populator.execute(dataSource);
    }

    private void executeScriptText(String script) {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(
                new ByteArrayResource(script.getBytes(StandardCharsets.UTF_8)));
        populator.setSqlScriptEncoding("UTF-8");
        populator.execute(dataSource);
    }

    private String metaGet(String key) {
        return jdbcTemplate.query("SELECT meta_value FROM sys_meta WHERE meta_key = ?",
                rs -> rs.next() ? rs.getString(1) : null, key);
    }

    private void metaPut(String key, String value) {
        int updated = jdbcTemplate.update("UPDATE sys_meta SET meta_value = ?, updated_at = CURRENT_TIMESTAMP WHERE meta_key = ?",
                value, key);
        if (updated == 0) {
            jdbcTemplate.update("INSERT INTO sys_meta (meta_key, meta_value) VALUES (?, ?)", key, value);
        }
    }
}
