package com.kaoyan.platform.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 存储层测试（审查 P1-1 / P1-6 / P1-7 / P3-3 / P4-3）：
 * 基础种子按版本重放、业务种子仅空库导入、版本化迁移一次性执行并记录、种子文件不含 UPDATE。
 */
class SeedAndMigrationTest {

    private static DataSource newDb() {
        String name = "seedtest_" + UUID.randomUUID().toString().replace("-", "");
        return new DriverManagerDataSource(
                "jdbc:h2:mem:" + name + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;"
                        + "CASE_INSENSITIVE_IDENTIFIERS=TRUE;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1", "sa", "");
    }

    private record Env(DataSource ds, JdbcTemplate jdbc, MigrationRunner runner, SeedDataInitializer init) {
    }

    private static Env newEnv() {
        DataSource ds = newDb();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        MigrationRunner runner = new MigrationRunner(ds, jdbc);
        SeedDataInitializer init = new SeedDataInitializer(ds, jdbc, runner);
        ReflectionTestUtils.setField(init, "autoInit", true);
        return new Env(ds, jdbc, runner, init);
    }

    private static long count(JdbcTemplate jdbc, String table) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
        return n == null ? 0 : n;
    }

    private static String meta(JdbcTemplate jdbc, String key) {
        List<String> list = jdbc.queryForList("SELECT meta_value FROM sys_meta WHERE meta_key = ?", String.class, key);
        return list.isEmpty() ? null : list.get(0);
    }

    @Test
    @DisplayName("P1-1：空库首次启动导入基础种子+业务种子+迁移；二次重启不覆盖管理端修改、不重复导入")
    void emptyDbImportsSeedAndRestartIsIdempotent() {
        Env env = newEnv();
        env.init().afterPropertiesSet();

        assertThat(count(env.jdbc(), "school_info")).isEqualTo(135);
        assertThat(count(env.jdbc(), "major_enrollment")).isEqualTo(235);
        assertThat(count(env.jdbc(), "admission_data")).isEqualTo(608);
        assertThat(count(env.jdbc(), "sys_dict")).isEqualTo(35);
        assertThat(meta(env.jdbc(), SeedDataInitializer.META_BIZ_INITIALIZED)).isEqualTo("1");
        assertThat(meta(env.jdbc(), SeedDataInitializer.META_BASE_VERSION)).isNotBlank();
        // 迁移已执行并记录（V001 门类回填 / V002 学科评估前缀）
        assertThat(env.runner().appliedVersions()).contains("V001", "V002");
        assertThat(env.runner().runPending()).isZero();

        // 管理端修改院校名称后再重启：业务种子不重放，修改保留
        env.jdbc().update("UPDATE school_info SET name = '管理端修改后的校名' WHERE id = 1");
        Long enrollmentId = env.jdbc().queryForObject("SELECT MIN(id) FROM major_enrollment", Long.class);
        env.jdbc().update("UPDATE major_enrollment SET plan_num = 999 WHERE id = ?", enrollmentId);
        env.init().afterPropertiesSet();
        assertThat(env.jdbc().queryForObject("SELECT name FROM school_info WHERE id = 1", String.class))
                .isEqualTo("管理端修改后的校名");
        assertThat(env.jdbc().queryForObject("SELECT plan_num FROM major_enrollment WHERE id = ?",
                Integer.class, enrollmentId)).isEqualTo(999);
        assertThat(count(env.jdbc(), "school_info")).isEqualTo(135);
        assertThat(env.runner().runPending()).isZero();
    }

    @Test
    @DisplayName("P1-1：仅预置字典（业务表为空）不阻止业务种子导入；存量库有业务数据则只补标记不覆盖")
    void presetDictDoesNotBlockBizSeedAndLegacyDbOnlyGetsMarker() {
        Env env = newEnv();
        env.init().afterPropertiesSet();

        // 场景一：字典仍在、业务表被清空、标记被移除 → 业务种子重新导入（旧实现会被 sys_dict 非空整份跳过）
        env.jdbc().update("DELETE FROM admission_data");
        env.jdbc().update("DELETE FROM major_enrollment");
        env.jdbc().update("DELETE FROM school_info");
        env.jdbc().update("DELETE FROM sys_meta WHERE meta_key = ?", SeedDataInitializer.META_BIZ_INITIALIZED);
        assertThat(count(env.jdbc(), "sys_dict")).isEqualTo(35);
        env.init().afterPropertiesSet();
        assertThat(count(env.jdbc(), "school_info")).isEqualTo(135);
        assertThat(count(env.jdbc(), "major_enrollment")).isEqualTo(235);
        assertThat(count(env.jdbc(), "admission_data")).isEqualTo(608);
        assertThat(meta(env.jdbc(), SeedDataInitializer.META_BIZ_INITIALIZED)).isEqualTo("1");

        // 场景二：存量老库（已有少量业务数据但没有初始化标记）→ 跳过业务种子并补记标记，不覆盖已有数据
        env.jdbc().update("DELETE FROM admission_data");
        env.jdbc().update("DELETE FROM major_enrollment");
        env.jdbc().update("DELETE FROM school_info WHERE id <> 1");
        env.jdbc().update("UPDATE school_info SET name = '存量老库校名' WHERE id = 1");
        env.jdbc().update("DELETE FROM sys_meta WHERE meta_key = ?", SeedDataInitializer.META_BIZ_INITIALIZED);
        env.init().afterPropertiesSet();
        assertThat(count(env.jdbc(), "school_info")).isEqualTo(1);
        assertThat(env.jdbc().queryForObject("SELECT name FROM school_info WHERE id = 1", String.class))
                .isEqualTo("存量老库校名");
        assertThat(meta(env.jdbc(), SeedDataInitializer.META_BIZ_INITIALIZED)).isEqualTo("1");
    }

    @Test
    @DisplayName("P1-1：基础种子按 seed-version 重放——版本变化时新增/修正的字典会对存量库生效")
    void baseSeedReplaysWhenVersionChanges() {
        Env env = newEnv();
        env.init().afterPropertiesSet();
        Long dictId = env.jdbc().queryForObject("SELECT MIN(id) FROM sys_dict", Long.class);
        env.jdbc().update("UPDATE sys_dict SET dict_value = '被手工改坏' WHERE id = ?", dictId);

        // 版本标记回退到旧值 → 重启后重放 seed-base（MERGE 恢复字典），版本标记更新为当前版本
        env.jdbc().update("UPDATE sys_meta SET meta_value = '0' WHERE meta_key = ?",
                SeedDataInitializer.META_BASE_VERSION);
        env.init().afterPropertiesSet();
        String restored = env.jdbc().queryForObject("SELECT dict_value FROM sys_dict WHERE id = ?", String.class, dictId);
        assertThat(restored).isNotEqualTo("被手工改坏");
        assertThat(meta(env.jdbc(), SeedDataInitializer.META_BASE_VERSION)).isNotEqualTo("0");
        assertThat(count(env.jdbc(), "sys_dict")).isEqualTo(35);
    }

    @Test
    @DisplayName("P1-7 / P3-3：迁移脚本一次性执行并记录；重放可补齐 NULL 门类（含 02/06/09/11）并仅对白名单档位补 0812: 前缀")
    void migrationsBackfillAllGatesAndWhitelistEvalPrefix() {
        Env env = newEnv();
        env.init().afterPropertiesSet();

        // 清空门类并追加 4 个历史缺失门类的行（02/06/09/11）
        env.jdbc().update("UPDATE major_enrollment SET mldm = NULL, mlmc = NULL");
        for (String gate : new String[]{"02", "06", "09", "11"}) {
            env.jdbc().update("INSERT INTO major_enrollment (year, school_id, major_code, major_name, initial_exam, dwzymc, xxfs) "
                    + "VALUES (2026, 1, ?, ?, '测试科目', '', '全日制')", gate + "0100", "门类测试" + gate);
        }
        // 学科评估：一条白名单纯档位（B+）应补 0812: 前缀，一条带前缀保持不动，一条非白名单保持不动
        env.jdbc().update("UPDATE school_info SET discipline_eval = 'B+' WHERE id = 1");
        env.jdbc().update("UPDATE school_info SET discipline_eval = '0812:A' WHERE id = 2");
        env.jdbc().update("UPDATE school_info SET discipline_eval = 'A+' WHERE id = 3");
        // 移除迁移记录以模拟旧库尚未执行（重放）
        env.jdbc().update("DELETE FROM sys_migration WHERE version IN ('V001','V002')");

        assertThat(env.runner().runPending()).isEqualTo(2);
        assertThat(env.runner().appliedVersions()).contains("V001", "V002");
        assertThat(count(env.jdbc(), "major_enrollment")).isEqualTo(239);
        // 所有行门类均已回填（含 02/06/09/11）
        Long nullGates = env.jdbc().queryForObject(
                "SELECT COUNT(*) FROM major_enrollment WHERE mldm IS NULL OR mlmc IS NULL", Long.class);
        assertThat(nullGates).isZero();
        Map<String, Object> g02 = env.jdbc().queryForMap(
                "SELECT mldm, mlmc FROM major_enrollment WHERE major_code = '020100' AND school_id = 1 AND year = 2026");
        assertThat(g02.get("mldm")).isEqualTo("02");
        assertThat(g02.get("mlmc")).isEqualTo("经济学");
        Map<String, Object> g11 = env.jdbc().queryForMap(
                "SELECT mldm, mlmc FROM major_enrollment WHERE major_code = '110100' AND school_id = 1 AND year = 2026");
        assertThat(g11.get("mlmc")).isEqualTo("军事学");

        // 白名单前缀：B+ → 0812:B+；已带前缀的 0812:A 不重复加前缀；A+ 也按白名单补前缀
        assertThat(env.jdbc().queryForObject("SELECT discipline_eval FROM school_info WHERE id = 1", String.class))
                .isEqualTo("0812:B+");
        assertThat(env.jdbc().queryForObject("SELECT discipline_eval FROM school_info WHERE id = 2", String.class))
                .isEqualTo("0812:A");
        assertThat(env.jdbc().queryForObject("SELECT discipline_eval FROM school_info WHERE id = 3", String.class))
                .isEqualTo("0812:A+");
        // 再次重放（删除记录）不会重复加前缀
        env.jdbc().update("DELETE FROM sys_migration WHERE version = 'V002'");
        assertThat(env.runner().runPending()).isEqualTo(1);
        assertThat(env.jdbc().queryForObject("SELECT discipline_eval FROM school_info WHERE id = 1", String.class))
                .isEqualTo("0812:B+");
    }

    @Test
    @DisplayName("P1-6 / P4-3：业务种子文件只含 MERGE 导入语句（无 UPDATE 校正），数据校正在版本化迁移中")
    void bizSeedContainsNoUpdateStatements() throws Exception {
        String script = new ClassPathResource("seed-biz.sql").getContentAsString(StandardCharsets.UTF_8);
        int updates = 0;
        for (String raw : script.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("--")) {
                continue;
            }
            if (line.regionMatches(true, 0, "UPDATE ", 0, 7)) {
                updates++;
            }
        }
        assertThat(updates).as("seed-biz.sql 不应包含 UPDATE 数据校正语句（应折叠进 MERGE 或迁移脚本）").isZero();
        // schema.sql 同样不含业务 UPDATE（数据校正由 migrations/V*.sql 执行）
        String schema = new ClassPathResource("schema.sql").getContentAsString(StandardCharsets.UTF_8);
        int schemaUpdates = 0;
        for (String raw : schema.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("--")) {
                continue;
            }
            if (line.regionMatches(true, 0, "UPDATE ", 0, 7)) {
                schemaUpdates++;
            }
        }
        assertThat(schemaUpdates).as("schema.sql 不应包含业务 UPDATE 语句").isZero();
    }
}
