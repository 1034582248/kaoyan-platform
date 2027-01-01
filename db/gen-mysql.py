#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
从 backend/src/main/resources 下的 DDL / 种子 / 迁移脚本生成 MySQL 8 初始化与升级脚本 db/init-mysql.sql。

输入：
  schema.sql                建表 + 索引（含 [H2-ONLY] 存量文件库自迁移段，生成时剥离）
  seed-base.sql             基础种子（字典 / 系统配置，按 seed-version 幂等重放）
  seed-biz.sql              业务种子（院校 / 招生 / 录取 / 资讯，仅空库首次导入）
  migrations/V*.sql         版本化数据迁移（按文件名升序，执行后记录 sys_migration）

转换点：
1. H2 的 MERGE INTO ... KEY(id)  ->  MySQL 的 INSERT IGNORE INTO ...（保留显式列名；不会覆盖管理端修改，审查 P1-6）
2. H2 的 CREATE INDEX IF NOT EXISTS  ->  MySQL 不支持该语法，改写为查 information_schema 后动态执行（可重复执行）
3. H2 的 ALTER TABLE ... RESTART WITH n  ->  MySQL AUTO_INCREMENT = n
4. 种子/迁移的执行记录写入 sys_meta / sys_migration（INSERT IGNORE 幂等）
5. 补充 CREATE DATABASE / USE

用法：python db/gen-mysql.py
说明（审查 P1-4）：docker-entrypoint-initdb.d 只在 MySQL 数据卷【首次创建】时执行本脚本；
已有数据卷升级时需手工重放本脚本（mysql -uroot -p < db/init-mysql.sql）或按 migrations/ 顺序执行增量迁移。
本脚本可重复执行：DDL 幂等、种子 INSERT IGNORE、迁移为幂等增量补齐。
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "backend" / "src" / "main" / "resources"
OUT = ROOT / "db" / "init-mysql.sql"

INDEX_RE = re.compile(
    r"CREATE\s+(UNIQUE\s+)?INDEX\s+IF\s+NOT\s+EXISTS\s+(\w+)\s+ON\s+(\w+)\s*\(([^)]*)\)\s*;",
    re.IGNORECASE,
)
MERGE_RE = re.compile(r"MERGE\s+INTO\s+(\w+)\s*(\([^)]*\))?\s*KEY\s*\(id\)\s*VALUES", re.IGNORECASE)
RESTART_RE = re.compile(
    r"ALTER\s+TABLE\s+(\w+)\s+ALTER\s+COLUMN\s+\w+\s+RESTART\s+WITH\s+(\d+)\s*;",
    re.IGNORECASE,
)
H2_ONLY_RE = re.compile(r"-- \[H2-ONLY\][\s\S]*?-- \[/H2-ONLY\]", re.IGNORECASE)
SEED_VERSION_RE = re.compile(r"seed-version:\s*(\S+)")


def convert_index(match: re.Match) -> str:
    unique = "UNIQUE " if match.group(1) else ""
    name, table, cols = match.group(2), match.group(3), match.group(4)
    create = f"CREATE {unique}INDEX {name} ON {table} ({cols})"
    return (
        f"-- 索引 {name}（幂等：已存在则跳过）\n"
        f"SET @ddl := (SELECT IF(COUNT(*) = 0, '{create}', 'SELECT 1')\n"
        f"  FROM information_schema.statistics\n"
        f"  WHERE table_schema = DATABASE() AND table_name = '{table}' AND index_name = '{name}');\n"
        f"PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;"
    )


def convert_seed(sql: str) -> str:
    sql = MERGE_RE.sub(lambda m: f"INSERT IGNORE INTO {m.group(1)} {m.group(2) or ''} VALUES", sql)
    sql = RESTART_RE.sub(lambda m: f"ALTER TABLE {m.group(1)} AUTO_INCREMENT = {m.group(2)};", sql)
    return sql


def meta_sql(key: str, value: str) -> str:
    return (
        "INSERT INTO sys_meta (meta_key, meta_value) VALUES "
        f"('{key}', '{value}') ON DUPLICATE KEY UPDATE meta_value = VALUES(meta_value);"
    )


def migrate_sql(version: str, description: str) -> str:
    desc = description.replace("'", "''")
    return (
        "INSERT IGNORE INTO sys_migration (version, description, applied_at) VALUES "
        f"('{version}', '{desc}', NOW());"
    )


def main() -> None:
    schema = (SRC / "schema.sql").read_text(encoding="utf-8")
    base_seed = (SRC / "seed-base.sql").read_text(encoding="utf-8")
    biz_seed = (SRC / "seed-biz.sql").read_text(encoding="utf-8")

    schema = H2_ONLY_RE.sub("-- （H2 存量库自迁移段已剥离：MySQL 空库建表即含新列，无需迁移）", schema)
    schema = INDEX_RE.sub(convert_index, schema)

    m = SEED_VERSION_RE.search(base_seed)
    base_version = m.group(1) if m else "0"
    base_seed = convert_seed(base_seed).rstrip() + "\n\n" + meta_sql("seed.base.version", base_version) + "\n"
    biz_seed = convert_seed(biz_seed).rstrip() + "\n\n" + meta_sql("seed.biz.initialized", "1") + "\n"

    mig_dir = SRC / "migrations"
    migration_files = sorted(mig_dir.glob("V*.sql")) if mig_dir.is_dir() else []
    migration_parts = []
    for f in migration_files:
        base = f.stem
        sep = base.find("__")
        version = base[:sep] if sep > 0 else base
        desc = base[sep + 2:].replace("_", " ") if sep > 0 else ""
        sql = f.read_text(encoding="utf-8").rstrip()
        migration_parts.append(
            f"-- 迁移 {version}：{desc}\n{sql}\n{migrate_sql(version, desc)}\n"
        )

    header = (
        "-- 考研信息管理与院校智能推荐平台 MySQL 8 初始化/升级脚本（由 db/gen-mysql.py 生成，请勿手工修改）\n"
        "-- 使用方式：mysql -uroot -p < db/init-mysql.sql\n"
        "-- 可重复执行：DDL 幂等（CREATE TABLE IF NOT EXISTS + 索引动态创建）；\n"
        "--   种子为 INSERT IGNORE（不覆盖管理端修改）；迁移为幂等增量补齐并记录在 sys_migration。\n"
        "-- 注意：docker-compose 挂载的 /docker-entrypoint-initdb.d 只在数据卷【首次创建】时执行。\n"
        "--   已有 MySQL 数据卷升级时请手工重放本脚本（或按 backend/src/main/resources/migrations/ 顺序执行增量迁移）。\n"
        "CREATE DATABASE IF NOT EXISTS kaoyan DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;\n"
        "USE kaoyan;\n\n"
    )
    parts = [header, "-- ========== 1. 表结构 / 索引（schema.sql） ==========\n", schema.strip(), "\n\n"]
    parts.append(f"-- ========== 2. 基础种子（seed-base.sql，版本 {base_version}） ==========\n")
    parts.append(base_seed.strip() + "\n\n")
    parts.append("-- ========== 3. 业务种子（seed-biz.sql，仅空库首次初始化使用） ==========\n")
    parts.append(biz_seed.strip() + "\n\n")
    parts.append("-- ========== 4. 版本化迁移（migrations/V*.sql） ==========\n")
    parts.append("INSERT IGNORE INTO catalog_version (id, version) VALUES (1, 0);\n\n")
    parts.extend(migration_parts)
    OUT.write_text("".join(parts) + "\n", encoding="utf-8")
    print(f"written: {OUT} ({OUT.stat().st_size} bytes, migrations={len(migration_files)}, base={base_version})")


if __name__ == "__main__":
    main()
