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
    return MERGE_RE.sub(lambda m: f"INSERT IGNORE INTO {m.group(1)} {m.group(2) or ''} VALUES", sql)


def main() -> None:
    schema = (SRC / "schema.sql").read_text(encoding="utf-8")
    data = (SRC / "data.sql").read_text(encoding="utf-8")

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
