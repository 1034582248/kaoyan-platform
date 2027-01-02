# 研招网硕士目录（zsml）爬虫

抓取 `https://yz.chsi.com.cn/zsml/` 硕士专业目录，产出标准化专业行（`school → majors[]`），供 `db/load-enrollments.py` 导入。

## 文件

| 文件 | 用途 |
| --- | --- |
| `crawl-zsml-full.mjs` | 主爬虫：按学校 × 门类抓专业列表与方向 |
| `chsi-fetch.mjs` | HTTP 抓取工具（重试 / 超时） |
| `analyze-zsml-truncation.mjs` | 截断率分析：行级 / 专业级 / 方向级、按门类与学校分布 |

## 两种模式

### 匿名模式（默认）

研招网匿名访问时列表接口每页锁定 10 条、不可翻页。爬虫通过维度分区保证每个查询 `totalCount <= 10`：

```
mldm（门类）→ yjxkdm（一级学科/专业学位类别）→ xwlx（学硕/专硕）→ xxfs（全日制/非全）
```

分区后仍 `>10` 的单元会尝试**逐专业码枚举回补**（候选顺序：已抓码池 → 前缀+00~99 → J/Z 类 → 其余字母），残余缺口记入 `stats.mldm[m].partitions_truncated`。

### 登录模式（`--cookie-file`）

提供研招网登录 Cookie 后所有列表可正常翻页，一次抓完，无需分区与回补。Cookie 从浏览器 DevTools「复制为 cURL (bash)」的 `-b '...'` 中提取（注意必须来自 `/zsml/rs/*.do` 的 XHR 请求，主站 Cookie 缺 `CHSICC_CLIENTFLAGZSML` 不生效）。

## 常用命令

```bash
# 全量（门类分 4 批：1=工学 2=经管法 3=文教理 4=其余），匿名
node crawl-zsml-full.mjs --batch all --schools schools.json --out zsml-full

# 干跑（不写文件，只列计划/待回补清单）
node crawl-zsml-full.mjs --batch all --dry-run

# 登录模式直接抓（推荐，数据一次抓全）
node crawl-zsml-full.mjs --batch all --cookie-file chsi-cookie.txt --rate 0.7

# 对已有输出做单元截断回补（匿名，逐码枚举）
node crawl-zsml-full.mjs --batch all --repair-cells

# 对已有输出做方向截断回补（需 Cookie，按 truncated 专业重取方向）
node crawl-zsml-full.mjs --batch all --cookie-file chsi-cookie.txt --refetch-truncated

# 截断率统计
node analyze-zsml-truncation.mjs --out zsml-full --tag batchall [--json out.json]
```

## 关键参数

| 参数 | 说明 |
| --- | --- |
| `--batch 1~4\|all` | 门类批次（D2=B 四批） |
| `--schools <file>` | 学校清单 JSON（`[{name, code}]`），不带则用内置 936 校 |
| `--out <dir>` | 输出目录，产出 `<out>/<tag>/schools/<dwdm>.json`、`progress/`、汇总与审计 |
| `--rate <r>` | 每秒请求数上限（默认 2.5，±15% 抖动） |
| `--cookie-file` / `CHSI_COOKIE` | 登录 Cookie（文件单行，自动清理 `Cookie:` 前缀/引号/换行） |
| `--year <y>` | 目录年度（默认取研招网当前年度） |
| `--force` | 忽略断点重新抓 |
| `--merge` | 结束后生成扁平 `batchN-majors.json` 与审计 `batchN-audit.json` |
| `--repair-cells` | 离线回补专业列表截断单元 |
| `--refetch-truncated` | 登录回补方向截断（含 `--dry-run` 列清单） |

## 断点续爬与停批

- 进度按学校 × 门类粒度落 `progress/<dwdm>.json`，完成的学校写 `schools/<dwdm>.json`，重跑自动跳过。
- 单请求失败重试 3 次（指数退避 + 抖动）。
- 遇到 412/403/429、验证码页或「访问太频繁」：先按 `--throttle-wait`（默认 20s）× n 递增退避重试 `--throttle-retries`（默认 3）次；仍失败则写 `STOP.json` 并 **exit 3**，下次默认拒跑，需 `--clear-stop` 解除。

## 限速经验（实测）

| 场景 | 速率 | 结果 |
| --- | --- | --- |
| 匿名 | 2.5 req/s | 数百请求无拦截 |
| 登录 | 2.5 / 1.2 req/s | 约 28~30 请求即「访问太频繁」 |
| 登录 | 0.7 req/s | 400+ 请求全程无拦截 |

**登录模式请用 `--rate 0.7` 或更低。**

## 输出行字段

标准行对齐导入五元组 `(专业代码, 院系, 学习方式)`，含：`major_code / major_name / dwzymc(院系) / xxfs / mldm / yjxkdm / initial_exam(初试科目) / plan_num / retest_note / direction_count / direction_total / truncated`。

## 数据验证

```bash
# 导入演练（不写库；--schools 用院校映射把名称解析为 school_id）
python db/load-enrollments.py --input batchall-majors.json --schools schools.json --dry-run
```
