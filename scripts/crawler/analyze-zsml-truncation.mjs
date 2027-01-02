#!/usr/bin/env node
/**
 * 研招网全量爬虫截断率分析
 *
 * 读取 <out>/<tag>/schools/*.json（单校标准化产出），统计：
 *   - 专业列表截断：stats.mldm[*].partitions_truncated（单元被匿名分页挡住 / 分区覆盖不足，
 *     会导致整个专业行缺失；可用 --repair-cells 匿名回补），以及回补记录 backfilled_cells
 *   - 行级截断率：truncated=true 的标准行 / 全部标准行（方向截断导致的行级缺失，需 Cookie/官网）
 *   - 院校级截断率：至少存在 1 条截断行的学校 / 已抓学校
 *   - 方向级丢失率：1 - Σdirection_count / Σdirection_total
 *   - 按门类、按学校、按 direction_total 区间的截断分布
 *
 * 用法：
 *   node analyze-zsml-truncation.mjs [--out zsml-full] [--tag batchall] [--top 20] [--json <file>] [--md <file>]
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))

function parseArgs(argv) {
  const o = { out: 'zsml-full', tag: '', top: 20, json: '', md: '', quiet: false }
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i]
    const next = () => argv[++i]
    if (a === '--out') o.out = next()
    else if (a === '--tag') o.tag = next()
    else if (a === '--top') o.top = parseInt(next(), 10) || 20
    else if (a === '--json') o.json = next()
    else if (a === '--md') o.md = next()
    else if (a === '--quiet') o.quiet = true
    else if (a === '--help' || a === '-h') {
      console.log('用法: node analyze-zsml-truncation.mjs [--out zsml-full] [--tag batchall] [--top 20] [--json file] [--md file]')
      process.exit(0)
    } else throw new Error('未知参数: ' + a)
  }
  o.out = path.resolve(__dirname, o.out)
  return o
}

function listTagDirs(opts) {
  if (opts.tag) return [path.join(opts.out, opts.tag)]
  if (!fs.existsSync(opts.out)) return []
  return fs.readdirSync(opts.out, { withFileTypes: true })
    .filter(d => d.isDirectory() && d.name.startsWith('batch'))
    .map(d => path.join(opts.out, d.name))
}

const GATE_NAMES = {
  '01': '哲学', '02': '经济学', '03': '法学', '04': '教育学', '05': '文学', '06': '历史学', '07': '理学',
  '08': '工学', '09': '农学', '10': '医学', '11': '军事学', '12': '管理学', '13': '艺术学', '14': '交叉学科'
}

const opts = parseArgs(process.argv.slice(2))
const tagDirs = listTagDirs(opts)

const schools = []
for (const dir of tagDirs) {
  const sd = path.join(dir, 'schools')
  if (!fs.existsSync(sd)) continue
  for (const f of fs.readdirSync(sd).filter(f => f.endsWith('.json')).sort()) {
    try {
      const s = JSON.parse(fs.readFileSync(path.join(sd, f), 'utf8'))
      if (s && Array.isArray(s.majors)) schools.push(s)
    } catch { /* ignore broken */ }
  }
}

if (!schools.length) {
  console.error('没有找到任何已完成学校输出，目录: ' + opts.out)
  process.exit(1)
}

const byGate = {}
const buckets = { '11-20': 0, '21-40': 0, '41-80': 0, '81+': 0 }
const majorAgg = new Map()
const truncatedSchools = []
const allTrunc = []
let rows = 0
let truncRows = 0
let dirsFetched = 0
let dirsTotal = 0
let emptyMajors = 0
let yearSet = new Set()
// 专业列表截断（单元级：整条专业行缺失）与匿名回补记录
const majorList = { cells: 0, missing_rows: 0, schools: 0, backfilled_cells: 0, backfilled_rows: 0, backfilled_probes: 0 }

for (const s of schools) {
  yearSet.add(s.year)
  for (const st of Object.values((s.stats && s.stats.mldm) || {})) {
    if (!st) continue
    let hasCell = false
    for (const t of st.partitions_truncated || []) {
      if (!t) continue
      majorList.cells++
      hasCell = true
      const got = t.fetched != null ? Number(t.fetched) : Number(t.covered || 0)
      majorList.missing_rows += Math.max(0, Number(t.total || 0) - got)
    }
    if (hasCell) majorList.schools++
    for (const b of st.backfilled_cells || []) {
      if (!b) continue
      majorList.backfilled_cells++
      majorList.backfilled_rows += Number(b.found || 0)
      majorList.backfilled_probes += Number(b.probed || 0)
    }
  }
  let sRows = 0
  let sTrunc = 0
  let sFetched = 0
  let sTotal = 0
  for (const m of s.majors) {
    rows++
    sRows++
    const dc = Number(m.direction_count || (m.directions || []).length || 0)
    const dt = Number(m.direction_total || dc)
    dirsFetched += dc
    dirsTotal += dt
    sFetched += dc
    sTotal += dt
    const gate = (m.mldm || String(m.major_code || '').slice(0, 2) || '??')
    if (!byGate[gate]) byGate[gate] = { name: GATE_NAMES[gate] || gate, rows: 0, truncRows: 0, dirsFetched: 0, dirsTotal: 0, schools: new Set() }
    byGate[gate].rows++
    byGate[gate].dirsFetched += dc
    byGate[gate].dirsTotal += dt
    byGate[gate].schools.add(s.dwdm)
    if (m.truncated || dt > dc) {
      truncRows++
      sTrunc++
      byGate[gate].truncRows++
      const dtBin = dt <= 20 ? '11-20' : dt <= 40 ? '21-40' : dt <= 80 ? '41-80' : '81+'
      buckets[dtBin]++
      allTrunc.push({
        dwdm: s.dwdm, school_name: s.school_name, mldm: gate, major_code: m.major_code, major_name: m.major_name,
        dwzymc: m.dwzymc, xxfs: m.xxfs, direction_count: dc, direction_total: dt, missing: Math.max(0, dt - dc)
      })
    }
    // 专业级聚合（同一学校同一专业代码）：其下多个院系行的方向数相加
    const mk = s.dwdm + '|' + m.major_code
    let mg = majorAgg.get(mk)
    if (!mg) { mg = { dwdm: s.dwdm, school_name: s.school_name, major_code: m.major_code, major_name: m.major_name, fetched: 0, total: 0, truncated: false, rows: 0, mldm: gate }; majorAgg.set(mk, mg) }
    mg.fetched += dc
    mg.total = Math.max(mg.total, dt)
    mg.rows += 1
    if (m.truncated || dt > dc) mg.truncated = true
    if (dt === 0) emptyMajors++
  }
  const rate = sRows ? sTrunc / sRows : 0
  truncatedSchools.push({
    dwdm: s.dwdm, school_name: s.school_name, rows: sRows, truncated_rows: sTrunc, rate: +rate.toFixed(4),
    majors: 0, truncated_majors: 0, dirs_fetched: 0, dirs_total: 0, dir_loss_rate: 0
  })
}

// 专业级聚合（学校 × 专业代码）回填方向指标，避免同一专业的多个院系行重复计 total
const schoolByCode = new Map(truncatedSchools.map(s => [s.dwdm, s]))
const majors = []
for (const mg of majorAgg.values()) {
  mg.total = Math.max(mg.total, mg.fetched)
  majors.push(mg)
  const s = schoolByCode.get(mg.dwdm)
  if (s) {
    s.majors++
    if (mg.truncated) s.truncated_majors++
    s.dirs_fetched += mg.fetched
    s.dirs_total += mg.total
  }
}
for (const s of truncatedSchools) s.dir_loss_rate = s.dirs_total ? +(1 - s.dirs_fetched / s.dirs_total).toFixed(4) : 0

const rate = rows ? truncRows / rows : 0
const majorTrunc = majors.filter(m => m.truncated).length
const majFetched = majors.reduce((n, m) => n + m.fetched, 0)
const majTotal = majors.reduce((n, m) => n + m.total, 0)
const majorRate = majors.length ? majorTrunc / majors.length : 0
const dirLoss = majTotal ? 1 - majFetched / majTotal : 0
const schoolsWithTrunc = truncatedSchools.filter(s => s.truncated_rows > 0).length

const gateRows = Object.entries(byGate)
  .map(([code, g]) => {
    const gm = majors.filter(m => String(m.major_code).slice(0, 2) === code)
    const gf = gm.reduce((n, m) => n + m.fetched, 0)
    const gt = gm.reduce((n, m) => n + m.total, 0)
    const gmTrunc = gm.filter(m => m.truncated).length
    return {
      code, name: g.name, rows: g.rows, truncated_rows: g.truncRows,
      row_rate: g.rows ? +(g.truncRows / g.rows).toFixed(4) : 0,
      majors: gm.length, truncated_majors: gmTrunc,
      major_rate: gm.length ? +(gmTrunc / gm.length).toFixed(4) : 0,
      dirs_fetched: gf, dirs_total: gt,
      dir_loss_rate: gt ? +(1 - gf / gt).toFixed(4) : 0,
      schools: g.schools.size
    }
  })
  .sort((a, b) => b.rows - a.rows)

const topSchools = [...truncatedSchools].sort((a, b) => b.truncated_rows - a.truncated_rows).slice(0, opts.top)
const report = {
  generated_at: new Date().toISOString(),
  out: opts.out,
  years: [...yearSet],
  schools_crawled: schools.length,
  schools_with_truncation: schoolsWithTrunc,
  school_truncation_rate: +(schoolsWithTrunc / schools.length).toFixed(4),
  rows,
  truncated_rows: truncRows,
  row_truncation_rate: +rate.toFixed(4),
  majors: majors.length,
  truncated_majors: majorTrunc,
  major_truncation_rate: +majorRate.toFixed(4),
  directions_fetched: majFetched,
  directions_total: majTotal,
  direction_loss_rate: +dirLoss.toFixed(4),
  directions_missing: Math.max(0, majTotal - majFetched),
  truncated_direction_buckets: buckets,
  major_list_truncation: majorList,
  by_gate: gateRows,
  top_schools: topSchools,
  truncated_majors_detail_count: allTrunc.length
}

if (!opts.quiet) {
  console.log(`\n=== 截断率分析（${path.basename(opts.out)}，年度 ${[...yearSet].join('/')}） ===`)
  console.log(`已抓学校: ${schools.length}    含截断学校: ${schoolsWithTrunc}（${(report.school_truncation_rate * 100).toFixed(1)}%）`)
  console.log(`标准行: ${rows}    截断行: ${truncRows}    行级截断率: ${(rate * 100).toFixed(2)}%`)
  console.log(`专业(校×代码): ${majors.length}    截断专业: ${majorTrunc}    专业级截断率: ${(majorRate * 100).toFixed(2)}%`)
  console.log(`方向: 取回 ${majFetched} / 应有 ${majTotal}    方向丢失率: ${(dirLoss * 100).toFixed(2)}%（缺 ${report.directions_missing} 个）`)
  console.log(`专业列表截断（整行缺失）: 残余单元 ${majorList.cells}（涉及 ${majorList.schools} 校，缺 ${majorList.missing_rows} 个专业行）；已匿名回补单元 ${majorList.backfilled_cells}、专业行 ${majorList.backfilled_rows}（探测 ${majorList.backfilled_probes} 次）`)
  console.log('\n-- 按门类 --')
  console.log('门类'.padEnd(10) + '行数'.padStart(7) + '截断行'.padStart(8) + '行截断率'.padStart(10) + '专业截断率'.padStart(11) + '方向丢失率'.padStart(11))
  for (const g of gateRows) {
    console.log(`${g.code} ${g.name}`.padEnd(10) + String(g.rows).padStart(7) + String(g.truncated_rows).padStart(8) +
      ((g.row_rate * 100).toFixed(1) + '%').padStart(10) + ((g.major_rate * 100).toFixed(1) + '%').padStart(11) + ((g.dir_loss_rate * 100).toFixed(1) + '%').padStart(11))
  }
  console.log('\n-- 截断专业的方向总数分布 --')
  for (const [k, v] of Object.entries(buckets)) console.log(`${k.padEnd(8)} ${v}`)
  console.log('\n-- 截断行最多的学校 Top ' + opts.top + ' --')
  for (const s of topSchools) {
    console.log(`${s.dwdm} ${s.school_name}`.padEnd(22) + `行 ${s.truncated_rows}/${s.rows} (${(s.rate * 100).toFixed(1)}%)  专业 ${s.truncated_majors}/${s.majors}  方向丢失 ${(s.dir_loss_rate * 100).toFixed(1)}%`)
  }
}

if (opts.json) {
  fs.writeFileSync(path.resolve(__dirname, opts.json), JSON.stringify(report, null, 2))
  console.log('\n已写 ' + path.resolve(__dirname, opts.json))
}
if (opts.md) {
  const md = []
  md.push('# 研招网全量爬虫截断率报告\n')
  md.push(`- 生成时间：${report.generated_at}`)
  md.push(`- 输出目录：${opts.out}`)
  md.push(`- 目录年度：${report.years.join('/')}`)
  md.push(`- 已抓学校：${report.schools_crawled}，含截断学校：${report.schools_with_truncation}（${(report.school_truncation_rate * 100).toFixed(1)}%）`)
  md.push(`- 标准行：${report.rows}，截断行：${report.truncated_rows}，行级截断率：${(report.row_truncation_rate * 100).toFixed(2)}%`)
  md.push(`- 专业（学校×专业代码）：${report.majors}，截断专业：${report.truncated_majors}，专业级截断率：${(report.major_truncation_rate * 100).toFixed(2)}%`)
  md.push(`- 方向：取回 ${report.directions_fetched} / 应有 ${report.directions_total}，丢失率：${(report.direction_loss_rate * 100).toFixed(2)}%`)
  md.push(`- 专业列表截断（整行缺失）：残余单元 ${majorList.cells}（涉及 ${majorList.schools} 校，缺 ${majorList.missing_rows} 个专业行）；已匿名回补单元 ${majorList.backfilled_cells}、专业行 ${majorList.backfilled_rows}\n`)
  md.push('## 按门类\n')
  md.push('| 门类 | 行数 | 截断行 | 行截断率 | 专业截断率 | 方向丢失率 | 学校数 |')
  md.push('|---|---:|---:|---:|---:|---:|---:|')
  for (const g of gateRows) {
    md.push(`| ${g.code} ${g.name} | ${g.rows} | ${g.truncated_rows} | ${(g.row_rate * 100).toFixed(1)}% | ${(g.major_rate * 100).toFixed(1)}% | ${(g.dir_loss_rate * 100).toFixed(1)}% | ${g.schools} |`)
  }
  md.push('\n## 截断专业的方向总数分布\n')
  md.push('| direction_total 区间 | 截断行数 |')
  md.push('|---|---:|')
  for (const [k, v] of Object.entries(buckets)) md.push(`| ${k} | ${v} |`)
  md.push('\n## 截断行最多的学校 Top ' + opts.top + '\n')
  md.push('| 学校 | 截断/总行 | 行截断率 | 方向丢失率 |')
  md.push('|---|---:|---:|---:|')
  for (const s of topSchools) {
    md.push(`| ${s.dwdm} ${s.school_name} | ${s.truncated_rows}/${s.rows} | ${(s.rate * 100).toFixed(1)}% | ${(s.dir_loss_rate * 100).toFixed(1)}% |`)
  }
  fs.writeFileSync(path.resolve(__dirname, opts.md), md.join('\n') + '\n')
  console.log('已写 ' + path.resolve(__dirname, opts.md))
}
