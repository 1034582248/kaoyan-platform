#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
全量招生目录独立导入通道（审查 P1-3）。

输入：标准 JSON（数组）或 CSV（新 14 列模板表头 / 或英文字段名），每行一条招生记录：
  必填：招生年度(year)、院校名称(school_name) 或 school_id、专业代码(major_code)、专业名称(major_name)、初试科目(initial_exam)
  选填：培养单位（院系）(dwzymc，默认 "")、学习方式(xxfs，默认 全日制)、复试科目、考纲说明、拟招生人数、学费、
        一级学科（"0812 计算机科学与技术" / "0812" / 名称）、数据来源(data_source，默认 "全量目录导入")
  门类 mldm/mlmc 由专业代码前 2 位推导（与 MajorEnrollment.GATE_NAMES 同源的 14 个门类），不接受手工指定。

幂等键（与 uk_enrollment 一致）：(year, school_id, major_code, dwzymc, xxfs)。
生成 SQL 的语义为「仅插入不存在的行」：
  - MySQL：INSERT IGNORE INTO ...（已存在的行整行跳过，不会覆盖管理端修改与 data_source 校正）
  - H2：INSERT INTO ... SELECT ... WHERE NOT EXISTS (...)
因此可重复执行、导入中断后重跑即可续跑（已完成的行自动跳过）。

用法：
  python db/load-enrollments.py --input dump.json --output db/load-enrollments.sql
  python db/load-enrollments.py --input enrollments.csv --schools schools.json --format h2 --tag 2026-full --output load-h2.sql
  python db/load-enrollments.py --input dump.json --dry-run
参数：
  --schools  可选 JSON 文件：[{"id":1,"name":"北京科技大学"}, ...]，用于把「院校名称」解析为 school_id
             （缺省时要求输入行内直接给出 school_id）
  --format   mysql（默认）或 h2
  --tag      可选批次标识：在 SQL 末尾写入 sys_migration 记录（版本号 LOAD-<tag>），便于追溯/续跑
  --no-bump  不追加目录版本号自增语句（默认追加，使运行中的实例在下次校验时失效缓存）
"""
import argparse
import csv
import json
from pathlib import Path

GATE_NAMES = {
    "01": "哲学", "02": "经济学", "03": "法学", "04": "教育学", "05": "文学", "06": "历史学", "07": "理学",
    "08": "工学", "09": "农学", "10": "医学", "11": "军事学", "12": "管理学", "13": "艺术学", "14": "交叉学科",
}

HEADER_ALIASES = {
    "year": "year", "招生年度": "year", "年度": "year",
    "school_id": "school_id", "院校id": "school_id", "学校id": "school_id",
    "school_name": "school_name", "院校名称": "school_name", "院校": "school_name", "学校": "school_name",
    "培养单位": "school_name",  # 旧 10 列模板的「培养单位」列实际是院校名称
    "dwzymc": "dwzymc", "培养单位（院系）": "dwzymc", "培养单位(院系)": "dwzymc", "院系": "dwzymc", "培养单位_院系": "dwzymc",
    "xxfs": "xxfs", "学习方式": "xxfs",
    "major_code": "major_code", "专业代码": "major_code",
    "major_name": "major_name", "专业名称": "major_name",
    "initial_exam": "initial_exam", "初试科目": "initial_exam",
    "retest_exam": "retest_exam", "复试科目": "retest_exam",
    "retest_note": "retest_note", "考纲说明": "retest_note",
    "plan_num": "plan_num", "拟招生人数": "plan_num",
    "tuition": "tuition", "学费(元/年)": "tuition", "学费（元/年）": "tuition", "学费": "tuition",
    "yjxk": "yjxk", "一级学科": "yjxk", "一级学科代码": "yjxkdm", "yjxkdm": "yjxkdm", "yjxkmc": "yjxkmc",
    "data_source": "data_source", "数据来源": "data_source",
}


def norm_key(k: str) -> str:
    k = str(k).strip().replace(" ", "")
    return HEADER_ALIASES.get(k, k)


def to_int(v):
    if v is None:
        return None
    s = str(v).strip().replace(",", "")
    if s == "":
        return None
    try:
        return int(float(s))
    except ValueError:
        return None


def sql_str(v) -> str:
    if v is None:
        return "NULL"
    return "'" + str(v).replace("\\", "\\\\").replace("'", "''") + "'"


def sql_int(v) -> str:
    return "NULL" if v is None else str(v)


def load_rows(path: Path):
    text = path.read_text(encoding="utf-8-sig")
    if path.suffix.lower() == ".json":
        data = json.loads(text)
        if isinstance(data, dict):
            data = data.get("records") or data.get("rows") or data.get("data") or []
        return [dict(r) for r in data]
    reader = csv.DictReader(text.splitlines())
    return [dict(r) for r in reader]


def normalize(raw: dict, school_by_name: dict, school_by_id: dict, default_source: str, errors: list, idx: int):
    row = {}
    for k, v in raw.items():
        if k is None:
            continue
        row[norm_key(k)] = v.strip() if isinstance(v, str) else v
    year = to_int(row.get("year"))
    if year is None or year < 2000:
        errors.append(f"第 {idx} 行：招生年度不合法（{row.get('year')}）")
        return None
    school_id = to_int(row.get("school_id"))
    school_name = str(row.get("school_name") or "").strip()
    if school_id is None:
        if school_by_name:
            school_id = school_by_name.get(school_name)
        if school_id is None:
            errors.append(f"第 {idx} 行：无法解析院校（院校名称={school_name or '空'}，请提供 school_id 或 --schools 映射）")
            return None
    major_code = str(row.get("major_code") or "").strip()
    major_name = str(row.get("major_name") or "").strip()
    initial_exam = str(row.get("initial_exam") or "").strip()
    if not major_code or not major_name or not initial_exam:
        errors.append(f"第 {idx} 行：专业代码、专业名称与初试科目不能为空")
        return None
    gate = major_code[:2] if len(major_code) >= 2 else ""
    if gate not in GATE_NAMES:
        errors.append(f"第 {idx} 行：专业代码格式不正确（{major_code}），应以标准学科门类代码（01~14）开头")
        return None
    dwzymc = str(row.get("dwzymc") or "").strip()
    xxfs = str(row.get("xxfs") or "").strip() or "全日制"
    if xxfs not in ("全日制", "非全日制"):
        errors.append(f"第 {idx} 行：学习方式仅支持 全日制 / 非全日制（当前：{xxfs}）")
        return None
    yjxkdm = str(row.get("yjxkdm") or "").strip() or None
    yjxkmc = str(row.get("yjxkmc") or "").strip() or None
    text = str(row.get("yjxk") or "").strip()
    if text and (not yjxkdm or not yjxkmc):
        parts = text.split(" ", 1)
        if len(parts) == 2 and parts[0].isdigit() and 4 <= len(parts[0]) <= 6:
            yjxkdm = yjxkdm or parts[0]
            yjxkmc = yjxkmc or (parts[1].strip() or None)
        elif text.isdigit() and 4 <= len(text) <= 6:
            yjxkdm = yjxkdm or text
        else:
            yjxkmc = yjxkmc or text
    ds = str(row.get("data_source") or "").strip() or default_source
    note = str(row.get("retest_note") or "").strip() or "官方未公布"
    rec = {
        "year": year, "school_id": school_id,
        "school_name": school_by_id.get(school_id, school_name),
        "major_code": major_code, "major_name": major_name, "initial_exam": initial_exam,
        "retest_exam": str(row.get("retest_exam") or "").strip() or None,
        "retest_note": note,
        "plan_num": to_int(row.get("plan_num")), "tuition": to_int(row.get("tuition")),
        "dwzymc": dwzymc, "xxfs": xxfs,
        "mldm": gate, "mlmc": GATE_NAMES[gate],
        "yjxkdm": yjxkdm, "yjxkmc": yjxkmc, "data_source": ds,
    }
    rec["key"] = (year, school_id, major_code, dwzymc, xxfs)
    return rec


COLS = ["year", "school_id", "major_code", "major_name", "initial_exam", "retest_exam", "retest_note",
        "plan_num", "tuition", "dwzymc", "xxfs", "mldm", "mlmc", "yjxkdm", "yjxkmc", "data_source"]


def value_list(rec):
    vals = []
    for c in COLS:
        v = rec[c]
        if c in ("year", "school_id", "plan_num", "tuition"):
            vals.append(sql_int(v))
        else:
            vals.append(sql_str(v))
    return ", ".join(vals)


def statement(rec, fmt: str) -> str:
    cols = ", ".join(COLS)
    if fmt == "h2":
        cond = (f"year = {rec['year']} AND school_id = {rec['school_id']} "
                f"AND major_code = {sql_str(rec['major_code'])} AND dwzymc = {sql_str(rec['dwzymc'])} "
                f"AND xxfs = {sql_str(rec['xxfs'])}")
        return (f"INSERT INTO major_enrollment ({cols})\n"
                f"SELECT {value_list(rec)}\n"
                f"WHERE NOT EXISTS (SELECT 1 FROM major_enrollment WHERE {cond});")
    return f"INSERT IGNORE INTO major_enrollment ({cols}) VALUES ({value_list(rec)});"


def main() -> None:
    ap = argparse.ArgumentParser(description="生成全量招生目录幂等导入 SQL（审查 P1-3）")
    ap.add_argument("--input", required=True, help="输入 JSON / CSV 文件")
    ap.add_argument("--output", default="db/load-enrollments.sql", help="输出 SQL 文件（默认 db/load-enrollments.sql）")
    ap.add_argument("--format", choices=["mysql", "h2"], default="mysql", help="目标方言：mysql（默认）/ h2")
    ap.add_argument("--schools", help="院校映射 JSON：[{\"id\":1,\"name\":\"北京科技大学\"}, ...]")
    ap.add_argument("--source", default="全量目录导入", help="缺省数据来源标注")
    ap.add_argument("--tag", help="批次标识：写入 sys_migration 记录 LOAD-<tag>")
    ap.add_argument("--no-bump", action="store_true", help="不追加目录版本号自增语句")
    ap.add_argument("--batch", type=int, default=500, help="每 N 条语句输出一个注释分块（默认 500）")
    ap.add_argument("--dry-run", action="store_true", help="只校验并输出统计，不写文件")
    args = ap.parse_args()

    school_by_name, school_by_id = {}, {}
    if args.schools:
        for s in json.loads(Path(args.schools).read_text(encoding="utf-8-sig")):
            school_by_name[str(s["name"]).strip()] = int(s["id"])
            school_by_id[int(s["id"])] = str(s["name"]).strip()

    rows = load_rows(Path(args.input))
    errors, records, seen = [], [], set()
    duplicates = 0
    for i, raw in enumerate(rows, start=1):
        rec = normalize(raw, school_by_name, school_by_id, args.source, errors, i)
        if rec is None:
            continue
        if rec["key"] in seen:
            duplicates += 1
            continue
        seen.add(rec["key"])
        records.append(rec)

    lines = [
        f"-- 全量招生目录导入 SQL（由 db/load-enrollments.py 生成；format={args.format}，批次={args.tag or '-'}）",
        "-- 幂等键 (year, school_id, major_code, dwzymc, xxfs)；仅插入不存在的行，不覆盖管理端修改。",
        "-- 重复执行 / 中断后续跑均安全：已存在的行自动跳过。",
    ]
    if args.format == "mysql":
        lines.append("SET NAMES utf8mb4;")
    lines.append("START TRANSACTION;" if args.format == "mysql" else "-- H2 自动提交，逐条幂等")
    for i, rec in enumerate(records, start=1):
        if (i - 1) % max(1, args.batch) == 0:
            lines.append(f"-- 批次 {i} ~ {min(i + max(1, args.batch) - 1, len(records))}")
        lines.append(statement(rec, args.format))
    lines.append("COMMIT;" if args.format == "mysql" else "-- done")
    if not args.no_bump:
        lines.append("-- 通知运行中的实例：目录版本号 +1（推荐缓存/专业字典快照在下次校验时失效重建）")
        lines.append("INSERT IGNORE INTO catalog_version (id, version) VALUES (1, 0);" if args.format == "mysql"
                     else "MERGE INTO catalog_version (id, version) KEY(id) VALUES (1, 0);")
        lines.append("UPDATE catalog_version SET version = version + 1 WHERE id = 1;")
    if args.tag:
        tag = "LOAD-" + args.tag
        desc = f"全量招生目录导入 {args.tag}（{len(records)} 行）".replace("'", "''")
        lines.append(f"INSERT INTO sys_migration (version, description) SELECT {sql_str(tag)}, {sql_str(desc)} "
                     f"WHERE NOT EXISTS (SELECT 1 FROM sys_migration WHERE version = {sql_str(tag)});")

    summary = {
        "input_rows": len(rows),
        "valid_unique_rows": len(records),
        "duplicate_rows_in_input": duplicates,
        "invalid_rows": len(errors),
        "errors_sample": errors[:20],
        "missing_school_name_to_id": sorted({r["school_name"] for r in records if r["school_name"] is None})[:20],
        "output": None if args.dry_run else args.output,
    }
    if not args.dry_run:
        out = Path(args.output)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text("\n".join(lines) + "\n", encoding="utf-8")
        summary["output_rows"] = len(records)
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    if errors:
        raise SystemExit(2)


if __name__ == "__main__":
    main()
