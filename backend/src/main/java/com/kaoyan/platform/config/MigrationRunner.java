package com.kaoyan.platform.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 版本化数据迁移执行器（轻量替代 Flyway，避免引入新依赖）。
 *
 * <p>迁移脚本位于 classpath:{@code migrations/V*.sql}，按文件名升序依次执行；已执行版本记录在
 * {@code sys_migration(version, description, applied_at)}，重启不会重复执行。</p>
 *
 * <p>约定：迁移脚本必须是幂等或只做增量补齐的语义（仅补 NULL、白名单校正、加列等），
 * 这样 MySQL 侧由 {@code db/init-mysql.sql} 内嵌同一批脚本时，对存量库重放也安全；
 * 新功能的一次性数据校正脚本请落到这里，不要再写进 {@code schema.sql}（每次启动都跑）
 * 或 {@code seed-biz.sql}（只在空库跑）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MigrationRunner {

    private static final String VERSION_TABLE = "sys_migration";

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    /** 执行所有尚未记录的迁移脚本，返回本次执行的个数 */
    public int runPending() {
        ensureTable();
        List<Script> scripts = scripts();
        Set<String> applied = appliedVersions();
        int executed = 0;
        for (Script s : scripts) {
            if (applied.contains(s.version())) {
                continue;
            }
            ResourceDatabasePopulator populator = new ResourceDatabasePopulator(s.resource());
            populator.setSqlScriptEncoding("UTF-8");
            populator.execute(dataSource);
            jdbcTemplate.update("INSERT INTO " + VERSION_TABLE + " (version, description) VALUES (?, ?)",
                    s.version(), s.description());
            executed++;
            log.info("已执行数据迁移脚本 {}（{}）", s.version(), s.description());
        }
        log.info("数据迁移脚本检查完成：共 {} 个，本次新执行 {} 个", scripts.size(), executed);
        return executed;
    }

    /** 已记录的版本（表不存在时先建表，兼容直接调用 appliedVersions 的测试场景） */
    public Set<String> appliedVersions() {
        ensureTable();
        return new HashSet<>(jdbcTemplate.queryForList("SELECT version FROM " + VERSION_TABLE, String.class));
    }

    /** 迁移目录中的全部版本号（按执行顺序） */
    public List<String> allVersions() {
        return scripts().stream().map(Script::version).toList();
    }

    private record Script(String version, String description, Resource resource) {
    }

    private List<Script> scripts() {
        List<Script> list = new ArrayList<>();
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:migrations/V*.sql");
            for (Resource r : resources) {
                String filename = r.getFilename();
                if (filename == null) {
                    continue;
                }
                String base = filename.substring(0, filename.length() - ".sql".length());
                int sep = base.indexOf("__");
                String version = sep > 0 ? base.substring(0, sep) : base;
                String desc = sep > 0 ? base.substring(sep + 2).replace('_', ' ') : "";
                list.add(new Script(version, desc, r));
            }
        } catch (IOException e) {
            throw new IllegalStateException("扫描数据迁移脚本失败：" + e.getMessage(), e);
        }
        list.sort(Comparator.comparing(Script::version));
        return list;
    }

    private void ensureTable() {
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS " + VERSION_TABLE + " ("
                + "version VARCHAR(64) PRIMARY KEY, "
                + "description VARCHAR(200), "
                + "applied_at DATETIME DEFAULT CURRENT_TIMESTAMP)");
    }
}
