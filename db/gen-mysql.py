#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
从 backend/src/main/resources/{schema.sql,data.sql} 生成 MySQL 8 初始化脚本。

转换点：
1. H2 的 MERGE INTO ... KEY(id)  ->  MySQL 的 INSERT IGNORE INTO ...（保留显式列名）
2. H2 的 CREATE INDEX IF NOT EXISTS  ->  MySQL 不支持该语法，改写为查 information_schema 后动态执行（可重复执行）
3. 补充 CREATE DATABASE / USE

用法：python db/gen-mysql.py
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "backend" / "src" / "main" / "resources"
OUT = ROOT / "db" / "init-mysql.sql"

INDEX_RE = re.compile(
    r"CREATE\s+INDEX\s+IF\s+NOT\s+EXISTS\s+(\w+)\s+ON\s+(\w+)\s*\(([^)]*)\)\s*;",
    re.IGNORECASE,
)
MERGE_RE = re.compile(r"MERGE\s+INTO\s+(\w+)\s*(\([^)]*\))?\s*KEY\s*\(id\)\s*VALUES", re.IGNORECASE)
# H2 的 id 序列重置 → MySQL 的 AUTO_INCREMENT（MySQL 会自动钳制到不低于已有最大 id）
RESTART_RE = re.compile(
    r"ALTER\s+TABLE\s+(\w+)\s+ALTER\s+COLUMN\s+\w+\s+RESTART\s+WITH\s+(\d+)\s*;",
    re.IGNORECASE,
)
# schema.sql 中的 H2 存量库自迁移段（ADD/DROP CONSTRAINT 等语法 MySQL 不支持），生成时整段剥离
H2_ONLY_RE = re.compile(r"-- \[H2-ONLY\][\s\S]*?-- \[/H2-ONLY\]", re.IGNORECASE)


def convert_index(match: re.Match) -> str:
    name, table, cols = match.group(1), match.group(2), match.group(3)
    create = f"CREATE INDEX {name} ON {table} ({cols})"
    return (
        f"-- 索引 {name}（幂等：已存在则跳过）\n"
        f"SET @ddl := (SELECT IF(COUNT(*) = 0, '{create}', 'SELECT 1')\n"
        f"  FROM information_schema.statistics\n"
        f"  WHERE table_schema = DATABASE() AND table_name = '{table}' AND index_name = '{name}');\n"
        f"PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;"
    )


def convert_data(sql: str) -> str:
    sql = MERGE_RE.sub(lambda m: f"INSERT IGNORE INTO {m.group(1)} {m.group(2) or ''} VALUES", sql)
    sql = RESTART_RE.sub(lambda m: f"ALTER TABLE {m.group(1)} AUTO_INCREMENT = {m.group(2)};", sql)
    return sql


def main() -> None:
    schema = (SRC / "schema.sql").read_text(encoding="utf-8")
    data = (SRC / "data.sql").read_text(encoding="utf-8")

    schema = H2_ONLY_RE.sub("-- （H2 存量库自迁移段已剥离：MySQL 空库建表即含新列，无需迁移）", schema)
    schema = INDEX_RE.sub(convert_index, schema)
    data = convert_data(data)

    header = (
        "-- 考研信息管理与院校智能推荐平台 MySQL 8 初始化脚本（由 db/gen-mysql.py 生成，请勿手工修改）\n"
        "-- 使用方式：mysql -uroot -p < db/init-mysql.sql （可重复执行，种子数据幂等）\n"
        "CREATE DATABASE IF NOT EXISTS kaoyan DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;\n"
        "USE kaoyan;\n\n"
    )
    OUT.write_text(header + schema + "\n\n" + data + "\n", encoding="utf-8")
    print(f"written: {OUT}")


if __name__ == "__main__":
    main()
