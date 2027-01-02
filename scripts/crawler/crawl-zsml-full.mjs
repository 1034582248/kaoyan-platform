#!/usr/bin/env node
/**
 * crawl-zsml-full.mjs — 研招网硕士专业目录全量爬虫框架（全量化改造 · 阶段四）
 *
 * 目标：把研招网 936 所招生单位的全部门类专业目录抓成标准化 JSON，
 *       再由 db/load-enrollments.py 生成幂等导入 SQL 落库。
 *
 * 数据源接口（2027-01 实测）：
 *   POST /zsml/rs/dws.do   招生单位检索（取 sign / schId）
 *   POST /zsml/rs/dwzys.do 院校专业列表（支持 mldm / yjxkdm / xwlx / xxfs 过滤）
 *   POST /zsml/rs/yjfxs.do 某专业的研究方向（院系、初试科目、拟招人数、学习方式、备注）
 *   GET  /zsml/code/yjxk/<mldm>.json  一级学科代码字典
 *   GET  /zsml/code/zyly.json         专业学位类别代码字典
 *   GET  /zsml/                       页面内 curYear 即当前目录年度
 *
 * 关键实测约束：
 *   1. 目录年度：页面 curYear 当前为 2027；年度随站点更新变化，脚本自动识别，也可 --year 覆盖。
 *   2. 匿名可见性：未登录时 dwzys.do / yjfxs.do 每页固定 10 条，翻页（start>=pageCount）返回
 *      「请登录」。因此匿名模式下：
 *        - 专业列表用分区查询保证每个查询 totalCount <= 10：
 *            mldm（门类）→ yjxkdm（一级学科 / 专业学位类别）→ xwlx（学术/专业）→ xxfs（全日制/非全）
 *          细分后仍 >10 的单元（如 0854 电子信息 12 条）用 zydm 精确过滤（6 位码，实测有效）
 *          逐码枚举补齐被挡在第二页之后的行（backfillCell）；--repair-cells 可对已有输出做离线回补。
 *        - 方向列表若 totalCount > 10，先翻第 1 页，再按 xxfs=1/2 补查（常可补回非全日制方向），
 *          仍取不全时在输出里标记 truncated 并在 stats 里记录，供核验报告汇总。
 *      提供 Cookie（--cookie 或环境变量 CHSI_COOKIE）时进入登录模式，可正常翻页取全。
 *   3. 反爬/限速：全局限速（默认 2.5 req/s，硬上限 3），连续失败 3 次重试；
 *      HTTP 412/403/429、HTML 验证码页、接口「频繁/验证/拦截」类拒绝 → 立即停批，
 *      写 输出目录/STOP.json 并以 exit code 3 退出；下次运行默认拒绝启动，
 *      确认风险解除后用 --clear-stop 清除标记再续跑。
 *   4. 断点续爬：每所学校一个进度文件（按门类粒度落盘），中断重跑只补未完成门类；
 *      完成一所学校后写 schools/<dwdm>.json 并把进度文件瘦身。
 *
 * 产出结构（--out 默认 ./zsml-full）：
 *   <out>/STOP.json                       停批标记（仅触发反爬时出现）
 *   <out>/state.json                      目录年度等全局状态
 *   <out>/codes-cache/                    代码字典缓存
 *   <out>/<tag>/progress/<dwdm>.json      每校断点（按门类）
 *   <out>/<tag>/schools/<dwdm>.json       每校标准化结果：school → majors[]（含 directions 明细）
 *   <out>/<tag>/<tag>-majors.json         --merge 生成的扁平数组，可直接喂给 db/load-enrollments.py
 *   <out>/<tag>/<tag>-audit.json          --merge 生成的数据校验/空值率/截断统计报告
 *   <out>/<tag>/last-run.json             最近一次运行摘要（请求数、失败校、停批信息）
 *   tag = batch1..batch4（--batch）或 mldm-08-02（--mldm 自定义）
 *
 * 用法示例：
 *   node crawl-zsml-full.mjs --batch 1                      # 批 1：工学（08）
 *   node crawl-zsml-full.mjs --batch 1 --limit 3 --out zsml-full-test   # 小规模试跑
 *   node crawl-zsml-full.mjs --batch 1 --only 10001,10335   # 指定学校
 *   node crawl-zsml-full.mjs --batch 2 --rate 2             # 限速 2 req/s
 *   node crawl-zsml-full.mjs --batch 1 --merge              # 仅汇总已抓学校，生成 majors/audit
 *   node crawl-zsml-full.mjs --batch 1 --clear-stop         # 确认反爬解除后清标记续跑
 *   CHSI_COOKIE="..." node crawl-zsml-full.mjs --batch 1    # 登录模式（可翻页）
 *
 * 依赖：同目录 chsi-fetch.mjs（fetchText/sleep）；Node 18+（原生 fetch）。
 */

import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { fetchText, sleep } from './chsi-fetch.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const HOST = 'https://yz.chsi.com.cn'
const BASE = HOST + '/zsml'

const XHR_HEADERS = {
  'Content-Type': 'application/x-www-form-urlencoded;charset=utf-8',
  'X-Requested-With': 'XMLHttpRequest',
  Origin: HOST
}

const GATE_NAMES = {
  '01': '哲学', '02': '经济学', '03': '法学', '04': '教育学', '05': '文学', '06': '历史学', '07': '理学',
  '08': '工学', '09': '农学', '10': '医学', '11': '军事学', '12': '管理学', '13': '艺术学', '14': '交叉学科'
}

// D2=B 分批计划（方案文档 四-2）
const BATCHES = {
  '1': { name: '工学', mldm: ['08'] },
  '2': { name: '经济学/管理学/法学', mldm: ['02', '12', '03'] },
  '3': { name: '文学/教育学/理学', mldm: ['05', '04', '07'] },
  '4': { name: '其余门类', mldm: ['01', '06', '09', '10', '11', '13', '14'] },
  all: { name: '全部门类', mldm: ['01', '02', '03', '04', '05', '06', '07', '08', '09', '10', '11', '12', '13', '14'] }
}

// 与 major_enrollment 列宽一致（落库前裁剪，避免导入失败）
const LIMITS = {
  major_name: 60, initial_exam: 100, retest_exam: 100, retest_note: 500,
  dwzymc: 60, yjxkdm: 6, yjxkmc: 50, mldm: 4, mlmc: 30, data_source: 100
}

const DEFAULTS = {
  rate: 2.5, maxRate: 3, retries: 3, timeout: 25000, pageSize: 10
}

// ────────────────────────────── 命令行 ──────────────────────────────

function printHelp() {
  console.log(`
研招网硕士专业目录全量爬虫（阶段四）

用法：
  node crawl-zsml-full.mjs --batch <1|2|3|4|all> [选项]
  node crawl-zsml-full.mjs --mldm 08,02 [选项]

分批（D2=B）：
  1 工学(08)   2 经济学(02)/管理学(12)/法学(03)   3 文学(05)/教育学(04)/理学(07)   4 其余门类(01,06,09,10,11,13,14)

选项：
  --batch <k>        批次 1-4 或 all
  --mldm <codes>     自定义门类代码列表（逗号分隔，与 --batch 二选一）
  --out <dir>        输出目录（默认 ./zsml-full）
  --schools <file>   院校清单 JSON（默认 ./chsi-schools.json，936 校）
  --only <codes>     只抓指定院校代码（逗号分隔，如 10001,10335）
  --limit <n>        本次最多处理 n 所（试跑用，按清单顺序）
  --rate <rps>       请求速率（默认 2.5，硬上限 3）
  --retries <n>      单请求失败重试次数（默认 3，不含首次）
  --throttle-wait <ms> 命中「访问太频繁」限流时首次退避毫秒数（默认 20000，逐次翻倍累加）
  --throttle-retries <n> 限流退避重试次数（默认 3，超过后写 STOP.json 停批）
  --year <yyyy>      覆盖自动识别的目录年度（默认从页面 curYear 识别）
  --cookie <str>     研招网登录 Cookie（也可用环境变量 CHSI_COOKIE）；提供后可翻页取全
  --cookie-file <p>  从文件读取 Cookie（整串，支持带 "Cookie:" 前缀与多余空白/换行）；
                     推荐用文件而不是命令行传参，避免凭证进入命令历史与日志
  --refetch-truncated 截断专项回补：只对已有输出中 truncated 的专业重取方向（需 Cookie），
                     不重抓专业列表，不消耗全量预算；干跑加 --dry-run
  --repair-cells     专业列表截断回补（匿名可做）：对已有输出中 partitions_truncated 的单元
                     （如 yjxkdm=0854 共 12 条只取到 10 条）按 zydm 精确枚举补齐缺失专业行，
                     对"分区覆盖不足"的门类重跑分区扫描；不重抓已完成部分，干跑加 --dry-run
  --force            忽略已完成学校/进度，重新抓取
  --merge            不抓取，只把已完成的 schools/*.json 汇总成 majors/audit
  --clear-stop       清除 STOP.json 停批标记后继续运行（确认反爬解除后再用）
  --dry-run          只打印本次计划，不发请求
  --quiet            精简日志
  -h, --help         显示帮助

退出码：0 全部完成；2 部分学校失败（可重跑续爬）；3 触发反爬停批或存在 STOP 标记；1 参数/环境错误。
`)
}

function parseCli(argv) {
  const o = {
    batch: null, mldm: null, out: path.join(__dirname, 'zsml-full'),
    schoolsFile: path.join(__dirname, 'chsi-schools.json'),
    only: [], limit: 0, rate: DEFAULTS.rate, retries: DEFAULTS.retries,
    year: 0, cookie: process.env.CHSI_COOKIE || '', cookieFile: '', force: false,
    throttleRetries: 3, throttleWait: 20000,
    merge: false, clearStop: false, dryRun: false, quiet: false, help: false,
    refetchTruncated: false, repairCells: false
  }
  for (let i = 0; i < argv.length; i++) {
    let a = argv[i]
    let v
    if (a.startsWith('--')) {
      const eq = a.indexOf('=')
      if (eq > 0) { v = a.slice(eq + 1); a = a.slice(0, eq) }
      else if (argv[i + 1] !== undefined && !argv[i + 1].startsWith('--')) v = argv[++i]
      switch (a) {
        case '--batch': o.batch = String(v || ''); break
        case '--mldm': o.mldm = String(v || '').split(',').map(s => s.trim()).filter(Boolean); break
        case '--out': o.out = path.resolve(String(v || o.out)); break
        case '--schools': o.schoolsFile = path.resolve(String(v || o.schoolsFile)); break
        case '--only': o.only = String(v || '').split(',').map(s => s.trim()).filter(Boolean); break
        case '--limit': o.limit = parseInt(v, 10) || 0; break
        case '--rate': o.rate = parseFloat(v); break
        case '--retries': o.retries = parseInt(v, 10); break
        case '--year': o.year = parseInt(v, 10) || 0; break
        case '--cookie': o.cookie = String(v || ''); break
        case '--cookie-file': o.cookieFile = path.resolve(String(v || '')); break
        case '--throttle-wait': o.throttleWait = Math.max(1000, parseInt(v, 10) || 20000); break
        case '--throttle-retries': o.throttleRetries = Math.max(0, parseInt(v, 10) || 0); break
        case '--force': o.force = true; break
        case '--refetch-truncated': o.refetchTruncated = true; break
        case '--repair-cells': o.repairCells = true; break
        case '--merge': o.merge = true; break
        case '--clear-stop': o.clearStop = true; break
        case '--dry-run': o.dryRun = true; break
        case '--quiet': o.quiet = true; break
        case '--help': o.help = true; break
        default: throw new Error('未知参数: ' + a)
      }
    } else if (a === '-h') o.help = true
    else throw new Error('无法识别的参数: ' + a)
  }
  if (!Number.isFinite(o.rate) || o.rate <= 0) o.rate = DEFAULTS.rate
  if (o.rate > DEFAULTS.maxRate) {
    console.warn(`[warn] --rate ${o.rate} 超过方案建议的 2~3 req/s，已按上限 ${DEFAULTS.maxRate} 执行`)
    o.rate = DEFAULTS.maxRate
  }
  if (o.rate < 0.2) o.rate = 0.2
  if (!Number.isFinite(o.retries) || o.retries < 0) o.retries = DEFAULTS.retries
  if (o.retries > 8) o.retries = 8
  // Cookie 来源优先级：--cookie > --cookie-file > 环境变量 CHSI_COOKIE
  if (o.cookieFile) {
    if (!fs.existsSync(o.cookieFile)) throw new Error('Cookie 文件不存在: ' + o.cookieFile)
    o.cookie = fs.readFileSync(o.cookieFile, 'utf8')
  }
  o.cookie = normalizeCookie(o.cookie)
  return o
}

/**
 * 归一化 Cookie 字符串：去掉 CR/LF/制表符、首尾空白、前导 "Cookie:" 标签、
 * 以及复制时常见的首尾引号。Cookie 必须是一行，换行会被 HTTP 头拒绝。
 */
function normalizeCookie(raw) {
  let s = String(raw || '').replace(/[\r\n\t]+/g, ' ').trim()
  s = s.replace(/^cookie\s*:\s*/i, '').trim()
  s = s.replace(/^["']|["']$/g, '').trim()
  return s
}

function resolveScope(opts) {
  if (opts.batch && opts.mldm) throw new Error('--batch 与 --mldm 不能同时使用')
  if (!opts.batch && !opts.mldm) throw new Error('必须指定 --batch <1-4|all> 或 --mldm <codes>')
  if (opts.mldm) {
    if (!opts.mldm.length) throw new Error('--mldm 不能为空')
    const bad = opts.mldm.filter(c => !GATE_NAMES[c])
    if (bad.length) throw new Error('未知门类代码: ' + bad.join(','))
    const scope = [...new Set(opts.mldm)]
    return { tag: 'mldm-' + scope.join('-'), batchName: '自定义门类', scope }
  }
  const b = BATCHES[opts.batch]
  if (!b) throw new Error('--batch 只支持 1/2/3/4/all，当前: ' + opts.batch)
  return { tag: 'batch' + opts.batch, batchName: b.name, scope: [...b.mldm] }
}

// ────────────────────────────── 通用工具 ──────────────────────────────

function ensureDir(dir) { fs.mkdirSync(dir, { recursive: true }) }

function atomicWrite(file, text) {
  ensureDir(path.dirname(file))
  const tmp = `${file}.tmp-${process.pid}-${Date.now()}`
  fs.writeFileSync(tmp, text)
  fs.renameSync(tmp, file)
}

function atomicWriteJSON(file, obj) { atomicWrite(file, JSON.stringify(obj, null, 2)) }

function safeReadJSON(file) {
  try { return JSON.parse(fs.readFileSync(file, 'utf8')) } catch { return null }
}

function clean(s) { return String(s == null ? '' : s).replace(/\s+/g, ' ').trim() }

function clip(s, max) {
  const t = String(s == null ? '' : s)
  if (max <= 0 || [...t].length <= max) return t
  return [...t].slice(0, max - 1).join('') + '…'
}

function snippet(s, n = 300) {
  const t = String(s == null ? '' : s).replace(/\s+/g, ' ').trim()
  return t.length > n ? t.slice(0, n) + '…' : t
}

function normName(s) { return String(s || '').replace(/[（）()\s·]/g, '') }

function fmtDur(ms) { return ms < 1000 ? ms + 'ms' : (ms / 1000).toFixed(1) + 's' }

// ────────────────────────────── 限速 / 统计 / 停批 ──────────────────────────────

class RateLimiter {
  constructor(rps) { this.min = 1000 / Math.max(rps, 0.1); this.next = 0 }
  async wait() {
    const now = Date.now()
    const at = Math.max(now, this.next)
    this.next = at + this.min * (0.85 + Math.random() * 0.3)
    if (at > now) await sleep(Math.round(at - now))
  }
}

class StopRunError extends Error {
  constructor(info) { super('停批: ' + info.reason); this.isStop = true; this.info = info }
}

function stopFile(opts) { return path.join(opts.out, 'STOP.json') }

function writeStop(ctx, info) {
  const payload = { at: new Date().toISOString(), reason: info.reason, ...info }
  try { atomicWriteJSON(stopFile(ctx.opts), payload) } catch (e) { console.error('[warn] 写 STOP.json 失败:', e.message) }
  ctx.stopInfo = payload
}

const CAPTCHA_RE = /验证码|人机验证|滑动验证|安全验证|访问过于频繁|操作过于频繁|请求过于频繁|访问异常|访问受限|系统检测到|forbidden|captcha|geetest|challenge/i

function isCaptchaBody(text) {
  const t = String(text || '')
  if (/^\s*</.test(t)) return true
  return CAPTCHA_RE.test(t)
}

function createContext(opts) {
  return {
    opts,
    limiter: new RateLimiter(opts.rate),
    cookie: opts.cookie || '',
    stopInfo: null,
    dictCache: new Map(),
    stats: { requests: 0, by_path: {}, bytes: 0, retries: 0, api_errors: 0, schools_done: 0, schools_failed: 0, majors: 0, directions: 0, started_at: new Date().toISOString() }
  }
}

function bump(ctx, key, n = 1) { ctx.stats[key] = (ctx.stats[key] || 0) + n }

// ────────────────────────────── HTTP 层（限速/重试/停批） ──────────────────────────────

/**
 * POST 研招网 JSON 接口。
 * 抛错约定：
 *   - StopRunError：触发反爬/停批，调用方应立即终止整个进程
 *   - err.loginRequired = true：接口要求登录（匿名分页会遇到），由业务层决定降级或报错
 *   - 其他 Error：重试耗尽或接口业务失败
 */
async function chsiPost(ctx, pathname, data, referer) {
  const url = BASE + pathname
  const headers = { ...XHR_HEADERS, Referer: referer || (BASE + '/dwzy.do') }
  if (ctx.cookie) headers.Cookie = ctx.cookie
  let lastErr
  let throttleCount = 0
  for (let attempt = 0; attempt <= ctx.opts.retries; attempt++) {
    if (attempt > 0) {
      bump(ctx, 'retries')
      await sleep(Math.round(1200 * Math.pow(2, attempt - 1) + Math.random() * 400))
    }
    await ctx.limiter.wait()
    let r
    try {
      r = await fetchText(url, { method: 'POST', headers, body: new URLSearchParams(data).toString(), timeout: DEFAULTS.timeout, retries: 1 })
    } catch (e) {
      lastErr = new Error(`网络错误 ${pathname}: ${e.message || e}`)
      continue
    }
    ctx.stats.requests++
    ctx.stats.by_path[pathname] = (ctx.stats.by_path[pathname] || 0) + 1
    ctx.stats.bytes += r.text.length

    if ([412, 403, 429].includes(r.status)) {
      writeStop(ctx, { reason: `HTTP ${r.status} 反爬/限流`, status: r.status, path: pathname, body: snippet(r.text) })
      throw new StopRunError(ctx.stopInfo)
    }
    if (r.status !== 200) { lastErr = new Error(`HTTP ${r.status} ${pathname}`); continue }
    if (isCaptchaBody(r.text)) {
      writeStop(ctx, { reason: '疑似验证码/反爬页面', status: r.status, path: pathname, body: snippet(r.text) })
      throw new StopRunError(ctx.stopInfo)
    }
    let j
    try { j = JSON.parse(r.text) } catch { lastErr = new Error(`非 JSON 响应 ${pathname}: ${snippet(r.text, 80)}`); continue }

    if (j && j.flag === false) {
      const rawMsg = j.msg
      const msg = typeof rawMsg === 'string' ? rawMsg : (rawMsg && rawMsg.msg) || ''
      if (/请登录|未登录|登录后/.test(msg)) {
        const e = new Error(msg || '请登录'); e.loginRequired = true; throw e
      }
      if (/频繁/.test(msg)) {
        // 平台限流：按指数退避等待重试，超过次数再停批
        const maxT = ctx.opts.throttleRetries
        if (throttleCount < maxT) {
          throttleCount++
          const waitMs = Math.round((ctx.opts.throttleWait || 20000) * throttleCount * (1 + Math.random() * 0.2))
          if (!ctx.opts.quiet) console.warn(`[throttle] ${pathname} 限流「${msg}」，等待 ${(waitMs / 1000).toFixed(0)}s 重试（${throttleCount}/${maxT}）`)
          bump(ctx, 'throttled')
          await sleep(waitMs)
          attempt--
          continue
        }
        writeStop(ctx, { reason: '接口拒绝: ' + msg, status: r.status, path: pathname, body: snippet(r.text) })
        throw new StopRunError(ctx.stopInfo)
      }
      if (/验证|异常|拒绝|禁止|拦截|稍后再试/.test(msg)) {
        writeStop(ctx, { reason: '接口拒绝: ' + msg, status: r.status, path: pathname, body: snippet(r.text) })
        throw new StopRunError(ctx.stopInfo)
      }
      bump(ctx, 'api_errors')
      lastErr = new Error(`接口失败 ${pathname}: ${msg || snippet(JSON.stringify(j.msg), 120)}`)
      continue
    }
    return j
  }
  throw lastErr || new Error('请求失败 ' + pathname)
}

async function chsiGetJsonCached(ctx, pathname, cacheFile) {
  if (ctx.dictCache.has(pathname)) return ctx.dictCache.get(pathname)
  const cached = safeReadJSON(cacheFile)
  if (cached) { ctx.dictCache.set(pathname, cached); return cached }
  const url = HOST + '/zsml' + pathname
  const headers = { Referer: BASE + '/dwzy.do' }
  if (ctx.cookie) headers.Cookie = ctx.cookie
  let lastErr
  for (let attempt = 0; attempt <= ctx.opts.retries; attempt++) {
    if (attempt > 0) { bump(ctx, 'retries'); await sleep(1000 * attempt + Math.random() * 300) }
    await ctx.limiter.wait()
    let r
    try { r = await fetchText(url, { headers, timeout: DEFAULTS.timeout, retries: 1 }) } catch (e) { lastErr = e; continue }
    ctx.stats.requests++
    ctx.stats.by_path[pathname] = (ctx.stats.by_path[pathname] || 0) + 1
    ctx.stats.bytes += r.text.length
    if ([412, 403, 429].includes(r.status)) {
      writeStop(ctx, { reason: `HTTP ${r.status} 反爬/限流`, status: r.status, path: pathname, body: snippet(r.text) })
      throw new StopRunError(ctx.stopInfo)
    }
    if (r.status !== 200) { lastErr = new Error(`HTTP ${r.status} ${pathname}`); continue }
    if (isCaptchaBody(r.text)) {
      writeStop(ctx, { reason: '疑似验证码/反爬页面', status: r.status, path: pathname, body: snippet(r.text) })
      throw new StopRunError(ctx.stopInfo)
    }
    try {
      const j = JSON.parse(r.text)
      atomicWriteJSON(cacheFile, j)
      ctx.dictCache.set(pathname, j)
      return j
    } catch { lastErr = new Error(`非 JSON 字典 ${pathname}: ${snippet(r.text, 80)}`); continue }
  }
  throw lastErr || new Error('字典获取失败 ' + pathname)
}

// ────────────────────────────── 年度识别 ──────────────────────────────

async function detectCatalogYear(ctx) {
  if (ctx.opts.year) return ctx.opts.year
  const stateFile = path.join(ctx.opts.out, 'state.json')
  const prev = safeReadJSON(stateFile) || {}
  let lastErr
  for (let attempt = 0; attempt <= ctx.opts.retries; attempt++) {
    if (attempt > 0) await sleep(1000 * attempt)
    await ctx.limiter.wait()
    let r
    try { r = await fetchText(BASE + '/', { timeout: DEFAULTS.timeout, retries: 1 }) } catch (e) { lastErr = e; continue }
    ctx.stats.requests++
    ctx.stats.by_path['/'] = (ctx.stats.by_path['/'] || 0) + 1
    ctx.stats.bytes += r.text.length
    if ([412, 403, 429].includes(r.status)) {
      writeStop(ctx, { reason: `HTTP ${r.status} 反爬/限流`, status: r.status, path: '/', body: snippet(r.text) })
      throw new StopRunError(ctx.stopInfo)
    }
    if (r.status !== 200) { lastErr = new Error('目录首页 HTTP ' + r.status); continue }
    const m = r.text.match(/curYear\s*:\s*["'](\d{4})["']/)
    if (m) {
      const year = parseInt(m[1], 10)
      atomicWriteJSON(stateFile, { ...prev, catalog_year: year, detected_at: new Date().toISOString(), catalog_url: BASE + '/' })
      return year
    }
    lastErr = new Error('目录首页未找到 curYear 年度标识')
  }
  if (prev.catalog_year) {
    console.warn(`[warn] 年度识别失败（${lastErr && lastErr.message}），沿用上次识别结果 ${prev.catalog_year}；如需强制请用 --year`)
    return prev.catalog_year
  }
  throw new Error(`目录年度识别失败: ${lastErr && lastErr.message}；请用 --year <yyyy> 指定`)
}

// ────────────────────────────── 院校 / 专业列表 ──────────────────────────────

async function resolveSchool(ctx, school) {
  const mk = (dwmc, dwdm) => ({
    dwmc, dwdm, ssdm: '', xxfs: '', dwlxs: 'all', tydxs: '', jsggjh: '', jsxbjh: '',
    start: '0', curPage: '1', pageSize: '20'
  })
  let j = await chsiPost(ctx, '/rs/dws.do', mk(school.name, ''), BASE + '/dw.do')
  let list = j?.msg?.list || []
  let hit = list.find(x => x.dwdm === school.code) ||
    list.find(x => normName(x.dwmc) === normName(school.name)) ||
    list.find(x => normName(x.dwmc).includes(normName(school.name)) || normName(school.name).includes(normName(x.dwmc)))
  if (!hit) {
    j = await chsiPost(ctx, '/rs/dws.do', mk('', school.code), BASE + '/dw.do')
    list = j?.msg?.list || []
    hit = list.find(x => x.dwdm === school.code)
  }
  if (!hit) throw new Error('研招网未匹配到招生单位')
  return { dwdm: hit.dwdm, dwmc: hit.dwmc, schId: hit.schId, sign: hit.sign, sign2: hit.sign2 || null }
}

function dwzysPayload(meta, filter, page) {
  const ps = DEFAULTS.pageSize
  return {
    dwdm: meta.dwdm, dwmc: meta.dwmc, schId: meta.schId, sign: meta.sign,
    zydm: filter.zydm || '', zymc: filter.zymc || '', xwlx: filter.xwlx || '',
    mldm: filter.mldm || '', yjxkdm: filter.yjxkdm || '', xxfs: filter.xxfs || '',
    tydxs: '', jsggjh: '', jsxbjh: '',
    start: String((page - 1) * ps), curPage: String(page), pageSize: String(ps)
  }
}

async function dwzysPage(ctx, meta, filter, page = 1) {
  const j = await chsiPost(ctx, '/rs/dwzys.do', dwzysPayload(meta, filter, page), BASE + '/dwzy.do')
  const msg = j?.msg || {}
  return {
    rows: Array.isArray(msg.list) ? msg.list : [],
    total: Number(msg.totalCount || 0),
    pageCount: Number(msg.pageCount || DEFAULTS.pageSize),
    totalPage: Number(msg.totalPage || 0)
  }
}

// 行键 = (专业代码, 学位类型)：dwzys 行按专业聚合，mxxfs 只是过滤参数回显
// （带 xxfs 过滤的单元查询返回 mxxfs='1'，不带过滤返回 ''），不能进键，否则同一行会重复
function majorRowKey(r) { return [r.zydm, r.xwlx || ''].join('|') }

/** 某门类对应的全部分区代码：一级学科（学术）+ 专业学位类别（前缀匹配门类） */
async function yjxkCodes(ctx, mldm) {
  const codes = new Set()
  try {
    const ac = await chsiGetJsonCached(ctx, `/code/yjxk/${mldm}.json`, path.join(ctx.opts.out, 'codes-cache', `yjxk-${mldm}.json`))
    for (const d of (ac && ac.dms) || []) if (d && d.dm) codes.add(String(d.dm))
  } catch (e) {
    if (e.isStop) throw e
    console.warn(`[warn] 一级学科字典获取失败 mldm=${mldm}: ${e.message}`)
  }
  try {
    const zy = await chsiGetJsonCached(ctx, '/code/zyly.json', path.join(ctx.opts.out, 'codes-cache', 'zyly.json'))
    for (const d of (zy && zy.dms) || []) {
      if (d && d.dm && String(d.dm).startsWith(mldm)) codes.add(String(d.dm))
    }
  } catch (e) {
    if (e.isStop) throw e
    console.warn(`[warn] 专业学位类别字典获取失败: ${e.message}`)
  }
  return [...codes]
}

// ────────────────────────────── 专业码候选池 / zydm 精确枚举回补 ──────────────────────────────

/**
 * 专业码候选池：prefix(4位) → Set(6位专业码)。
 * 来源为输出目录下所有 tag 的 schools/*.json 中已出现过的专业码（按需构建，进程内缓存）。
 * 用于在单元截断回补时优先探测"别的学校同前缀出现过的码"，减少枚举探测次数。
 */
function getCodePool(ctx) {
  if (ctx.codePool) return ctx.codePool
  const pool = new Map()
  const addCode = c => {
    const code = String(c || '')
    if (code.length !== 6) return
    const p = code.slice(0, 4)
    if (!pool.has(p)) pool.set(p, new Set())
    pool.get(p).add(code)
  }
  try {
    for (const d of fs.readdirSync(ctx.opts.out, { withFileTypes: true })) {
      if (!d.isDirectory()) continue
      const sd = path.join(ctx.opts.out, d.name, 'schools')
      if (!fs.existsSync(sd)) continue
      for (const f of fs.readdirSync(sd)) {
        if (!f.endsWith('.json')) continue
        const s = safeReadJSON(path.join(sd, f))
        for (const m of (s && s.majors) || []) addCode(m.major_code)
      }
    }
  } catch (e) { console.warn('[warn] 专业码候选池扫描失败:', e.message) }
  ctx.codePool = pool
  return pool
}

function poolAddRows(ctx, rows) {
  if (!ctx.codePool) return
  for (const m of rows || []) {
    const code = String(m.major_code || m.zydm || '')
    if (code.length !== 6) continue
    const p = code.slice(0, 4)
    if (!ctx.codePool.has(p)) ctx.codePool.set(p, new Set())
    ctx.codePool.get(p).add(code)
  }
}

/** 精确探测：某单元（mldm+yjxkdm+xwlx+xxfs）下是否存在指定 6 位专业码的行 */
async function probeZydmRow(ctx, meta, cell, code) {
  const payload = dwzysPayload(meta, {
    mldm: cell.mldm || '', yjxkdm: cell.yjxkdm || '', xwlx: cell.xwlx || '', xxfs: cell.xxfs || '',
    zydm: code
  }, 1)
  let last = { total: 0, rows: [] }
  for (let attempt = 0; attempt < 2; attempt++) {
    if (attempt > 0) await sleep(600)
    const j = await chsiPost(ctx, '/rs/dwzys.do', payload, BASE + '/dwzy.do')
    const msg = j?.msg || {}
    last = { total: Number(msg.totalCount || 0), rows: Array.isArray(msg.list) ? msg.list : [] }
    // 限速静默丢包时会出现 total>0 但 list 空，重试一次
    if (!(last.total > 0 && last.rows.length === 0)) break
  }
  return last
}

/**
 * 单元级专业列表截断的匿名回补。
 * 匿名模式下 dwzys.do 每页固定 10 条、翻页返回"请登录"；当某单元细分到 xwlx+xxfs 后仍 total>10 时，
 * 用 zydm 精确过滤（6 位码，实测有效）逐码探测，把被挤到第 2 页之后的专业行补回来。
 *
 * 候选码顺序：
 *   ① 候选池中同前缀（4 位）已出现过的专业码（命中率高，探测少）
 *   ② 前缀 + 00~99 顺序枚举
 *   ③ 自设/交叉学科常用后缀 J0~J9、Z0~Z9
 *   ④ 仍不足时再按其余字母 A~Y 兜底
 * 找到 need 条即停。
 */
async function backfillCell(ctx, meta, cell, baseRows, need) {
  const prefix = String(cell.yjxkdm || '')
  const out = { rows: [], probed: 0 }
  if (!prefix || prefix.length !== 4 || need <= 0) return out
  const fetchedCodes = new Set((baseRows || []).map(r => r && r.zydm).filter(Boolean))
  const probed = new Set()

  const tryCode = async code => {
    if (!code || code.length !== 6 || !code.startsWith(prefix)) return
    if (probed.has(code) || fetchedCodes.has(code)) return
    probed.add(code)
    out.probed++
    const p = await probeZydmRow(ctx, meta, cell, code)
    for (const r of p.rows) {
      if (!r || r.zydm !== code) continue
      if (out.rows.some(x => majorRowKey(x) === majorRowKey(r))) continue
      out.rows.push(r)
    }
  }

  const pool = getCodePool(ctx).get(prefix)
  if (pool) {
    for (const code of [...pool].sort()) {
      if (out.rows.length >= need) break
      await tryCode(code)
    }
  }
  if (out.rows.length < need) {
    for (let i = 0; i < 100 && out.rows.length < need; i++) {
      await tryCode(prefix + String(i).padStart(2, '0'))
    }
  }
  if (out.rows.length < need) {
    for (const L of ['J', 'Z']) {
      for (let i = 0; i < 10 && out.rows.length < need; i++) await tryCode(prefix + L + i)
    }
  }
  if (out.rows.length < need) {
    for (const L of 'ABCDEFGHIKLMNOPQRSTUVWXY') {
      for (let i = 0; i < 10 && out.rows.length < need; i++) await tryCode(prefix + L + i)
    }
  }
  return out
}

/**
 * 拉取某校某门类的全部专业行。
 * 匿名模式：先查 mldm 首页；>10 条则按 yjxkdm 分区查，单个一级学科仍 >10 再按 xwlx/xxfs 细分；
 *           细分后仍 >10 的单元用 zydm 精确枚举补齐（backfillCell）。
 * 登录模式：直接按页翻完。
 */
async function listMajors(ctx, meta, mldm) {
  const all = new Map()
  const add = rows => { for (const r of rows) if (r && r.zydm) all.set(majorRowKey(r), r) }

  const p1 = await dwzysPage(ctx, meta, { mldm })
  add(p1.rows)
  if (p1.total <= p1.rows.length) {
    return { rows: [...all.values()], totalReported: p1.total, truncs: [], partitionsQueried: 1, backfilled: [] }
  }

  if (ctx.cookie) {
    let page = 2
    while (all.size < p1.total && page <= 500) {
      const p = await dwzysPage(ctx, meta, { mldm }, page)
      const before = all.size
      add(p.rows)
      if (!p.rows.length || all.size === before) break
      page++
    }
    const truncs = all.size < p1.total ? [{ mldm, reason: '翻页后仍不足', total: p1.total, fetched: all.size }] : []
    return { rows: [...all.values()], totalReported: p1.total, truncs, partitionsQueried: page - 1, backfilled: [] }
  }

  // 匿名模式：按一级学科/专业学位类别分区
  const codes = await yjxkCodes(ctx, mldm)
  for (const r of p1.rows) {
    if (r && r.yjxkdm && !codes.includes(String(r.yjxkdm))) codes.unshift(String(r.yjxkdm))
  }
  let covered = 0
  let partitions = 1
  const truncs = []
  const backfilled = []
  const codeTotals = new Map()

  const handleOverflow = async (filter, total) => {
    let fetched = 0
    let anyTrunc = false
    for (const w of [{ xwlx: 'xs' }, { xwlx: 'zyxw' }]) {
      const q2 = await dwzysPage(ctx, meta, { ...filter, ...w })
      partitions++
      if (q2.total === 0) continue
      if (q2.total <= q2.rows.length) { add(q2.rows); fetched += q2.total; continue }
      for (const m of [{ xxfs: '1' }, { xxfs: '2' }]) {
        const q3 = await dwzysPage(ctx, meta, { ...filter, ...w, ...m })
        partitions++
        if (q3.total === 0) continue
        add(q3.rows)
        let got = 0
        if (q3.total > q3.rows.length) {
          // 细分后仍超过一页：按 zydm 精确枚举补齐缺失的专业行
          const cell = { mldm, yjxkdm: filter.yjxkdm, xwlx: w.xwlx, xxfs: m.xxfs }
          const need = q3.total - q3.rows.length
          const bf = await backfillCell(ctx, meta, cell, q3.rows, need)
          got = bf.rows.length
          if (got) {
            add(bf.rows)
            backfilled.push({ ...cell, total: q3.total, fetched_before: q3.rows.length, found: got, probed: bf.probed })
          }
          if (got < need) {
            anyTrunc = true
            truncs.push({ mldm, ...cell, total: q3.total, fetched: q3.rows.length + got })
          }
        }
        fetched += Math.min(q3.total, q3.rows.length + got)
      }
    }
    if (!anyTrunc && fetched < total) truncs.push({ mldm, ...filter, total, fetched, reason: '细分后仍不足' })
  }

  const queryPartition = async code => {
    let q = await dwzysPage(ctx, meta, { yjxkdm: code })
    partitions++
    if (q.total > 0 && q.rows.length === 0) {
      await sleep(500)
      q = await dwzysPage(ctx, meta, { yjxkdm: code })
      partitions++
    }
    codeTotals.set(code, q.total)
    covered += q.total
    if (q.total === 0) return
    if (q.total <= q.rows.length) { add(q.rows); return }
    await handleOverflow({ yjxkdm: code }, q.total)
  }

  for (const code of codes) {
    if (covered >= p1.total) break
    await queryPartition(code)
  }
  // 分区覆盖不足多为个别分区瞬时返回 0（限速静默丢包）→ 对返回 0 的分区补扫一遍
  if (covered < p1.total) {
    for (const code of codes) {
      if (covered >= p1.total) break
      if (codeTotals.has(code) && codeTotals.get(code) === 0) await queryPartition(code)
    }
  }
  if (covered < p1.total) {
    truncs.push({ mldm, reason: '分区覆盖不足', total: p1.total, covered })
  }
  if (process.env.KZ_DEBUG_MAJORS) {
    const rows = [...all.values()]
    const uniqZ = new Set(rows.map(r => r.zydm))
    console.error(`[dbg] mldm=${mldm} rows=${rows.length} distinctZydm=${uniqZ.size} covered=${covered} total=${p1.total} backfilled=${JSON.stringify(backfilled)}`)
  }
  return { rows: [...all.values()], totalReported: p1.total, truncs, partitionsQueried: partitions, backfilled }
}

// ────────────────────────────── 研究方向 ──────────────────────────────

function yjfxsPayload(meta, row, start, totalCount, xxfsOverride) {
  return {
    zydm: row.zydm, zymc: row.zymc, dwdm: meta.dwdm,
    // 不使用 row.mxxfs：它只是 dwzys 列表过滤参数的回显（带 xxfs 过滤时返回 '1'/'2'，否则 ''），
    // 而一个专业行可能同时有全日制与非全日制方向；方向接口传 xxfs 会真实过滤，传 '' 才能取全两类
    xxfs: xxfsOverride !== undefined ? xxfsOverride : '',
    dwlxs: row.mdwlxs || '', tydxs: row.mtydxs || '', jsggjh: row.mjsggjh || '', jsxbjh: row.mjsxbjh || '',
    start: String(start), pageSize: String(DEFAULTS.pageSize), totalCount: String(totalCount || 0)
  }
}

async function yjfxsPage(ctx, meta, row, start, totalCount, xxfsOverride) {
  const j = await chsiPost(ctx, '/rs/yjfxs.do', yjfxsPayload(meta, row, start, totalCount, xxfsOverride), BASE + '/dwzy.do')
  const msg = j?.msg || {}
  return {
    items: Array.isArray(msg.list) ? msg.list : [],
    total: Number(msg.totalCount || 0),
    pageCount: Number(msg.pageCount || DEFAULTS.pageSize)
  }
}

function dirKey(d) {
  return d.id || [d.zyyjfxdm, d.dwdm, d.yxsmc, d.yjfxdm, d.yjfxmc, d.xxfs].join('|')
}

/**
 * 拉取一个专业行的研究方向。
 * - 登录模式：按页翻完。
 * - 匿名模式：首页 + total>10 时补查 xxfs=1/2（补回被挤到后面页的非全日制方向）；仍不足记 truncated。
 */
async function fetchDirections(ctx, meta, row) {
  const byId = new Map()
  const add = items => { for (const d of items) if (d) byId.set(dirKey(d), d) }

  const d1 = await yjfxsPage(ctx, meta, row, 0, 0)
  add(d1.items)
  const total = d1.total
  let pageCount = d1.pageCount || DEFAULTS.pageSize

  if (ctx.cookie) {
    let start = pageCount
    let guard = 0
    while (byId.size < total && start <= 5000 && guard < 300) {
      const p = await yjfxsPage(ctx, meta, row, start, total)
      if (!p.items.length) break
      const before = byId.size
      add(p.items)
      if (byId.size === before) break
      pageCount = p.pageCount || pageCount
      start += pageCount
      guard++
    }
  } else if (total > byId.size) {
    for (const mode of ['1', '2']) {
      try {
        const p = await yjfxsPage(ctx, meta, row, 0, 0, mode)
        add(p.items)
      } catch (e) {
        if (e.isStop) throw e
        if (e.loginRequired) break
        // 分区补查失败不致命，保留首页结果
      }
    }
  }
  return { items: [...byId.values()], total, fetched: byId.size, truncated: byId.size < total }
}

// ────────────────────────────── 标准化 ──────────────────────────────

function kmComboString(combo) {
  if (!combo) return ''
  return ['km1Vo', 'km2Vo', 'km3Vo', 'km4Vo']
    .map(k => combo[k])
    .filter(k => k && k.kskmdm && !/^--$/.test(String(k.kskmdm)) && !/无/.test(String(k.kskmmc || '')))
    .map(k => `${k.kskmdm} ${k.kskmmc}`)
    .join(' / ')
}

function collectExamCombos(d) {
  const out = []
  const list = Array.isArray(d.kskmz) ? d.kskmz : []
  for (const combo of list) {
    const s = kmComboString(combo)
    if (s) out.push(s)
  }
  if (!out.length && d.kskmz_detail) { /* 预留 */ }
  return [...new Set(out)]
}

function parsePlanNum(d) {
  if (d.nzsrs != null && Number(d.nzsrs) > 0) return Number(d.nzsrs)
  const s = String(d.nzsrsstr || '')
  const patterns = [/专业[：:]\s*(\d+)/, /研究方向[：:]\s*(\d+)/, /\(不含推免\)/, /(\d+)\s*\(/, /(\d+)/]
  for (const re of patterns) {
    const m = s.match(re)
    if (m && m[1]) return parseInt(m[1], 10)
  }
  return null
}

/**
 * 把一个门类下抓到的（专业行 × 方向）整理成与导入五元组对齐的专业行：
 *   一行 = (school, major_code, dwzymc 院系, xxfs 学习方式)，方向合并进 retest_note。
 */
function buildMajorsForMldm(meta, year, mldm, rowResults, stats) {
  const groups = new Map()

  for (const { row, dirs } of rowResults) {
    for (const d of dirs.items) {
      const yxsmc = clean(d.yxsmc || '')
      const xxfs = d.xxfs === '2' ? '非全日制' : '全日制'
      const key = [row.zydm, yxsmc, xxfs].join('|')
      let g = groups.get(key)
      if (!g) {
        g = {
          zydm: row.zydm, zymc: row.zymc, yxsmc, xxfs,
          xwlx: row.xwlx || '', xwlxmc: row.xwlxmc || '',
          yjxkdm: row.yjxkdm || d.yjxkdm || '', yjxkmc: row.yjxkmc || d.yjxkmc || '',
          mldm: row.mldm || d.mldm || mldm, mlmc: row.mlmc || d.mlmc || '',
          dirs: new Map(), examCounts: new Map(), planCandidates: [], notes: new Set(),
          truncated: false, totalDirs: 0
        }
        groups.set(key, g)
      }
      g.dirs.set(dirKey(d), d)
      for (const s of collectExamCombos(d)) g.examCounts.set(s, (g.examCounts.get(s) || 0) + 1)
      const p = parsePlanNum(d)
      if (p != null) g.planCandidates.push(p)
      const zybz = clean(d.zybz || '')
      if (zybz) g.notes.add(zybz)
    }
    if (dirs.truncated) {
      for (const g of groups.values()) {
        if (g.zydm === row.zydm) {
          g.truncated = true
          g.totalDirs = Math.max(g.totalDirs, Number(dirs.total || 0))
        }
      }
    }
  }

  const out = []
  for (const g of groups.values()) {
    const gate = String(g.zydm || '').slice(0, 2)
    const outMldm = GATE_NAMES[gate] ? gate : (g.mldm || gate)
    const outMlmc = GATE_NAMES[outMldm] || g.mlmc || ''
    const dirsList = [...g.dirs.values()]

    // 初试科目：取出现次数最多的组合（并列取先出现），其余组合写入 retest_note
    let exam = ''
    let best = -1
    for (const [s, c] of g.examCounts) {
      if (c > best) { best = c; exam = s }
    }
    if (!exam) {
      stats.skipped_no_exam = stats.skipped_no_exam || []
      stats.skipped_no_exam.push({ major_code: g.zydm, major_name: g.zymc, dwzymc: g.yxsmc, xxfs: g.xxfs })
      continue
    }
    if (g.truncated) {
      stats.direction_truncated = stats.direction_truncated || []
      stats.direction_truncated.push({ major_code: g.zydm, major_name: g.zymc, dwzymc: g.yxsmc, xxfs: g.xxfs, total: g.totalDirs, fetched: dirsList.length })
    }

    const altExams = [...g.examCounts.entries()]
      .filter(([s]) => s !== exam)
      .sort((a, b) => b[1] - a[1])
      .map(([s]) => s)
      .slice(0, 2)

    const planNums = g.planCandidates.filter(n => Number.isFinite(n))
    const planNum = planNums.length ? Math.max(...planNums) : null
    const dirNames = [...new Set(dirsList.map(d => clean(d.yjfxmc || '')).filter(Boolean))]
    const planRaw = [...new Set(dirsList.map(d => clean(d.nzsrsstr || '')).filter(Boolean))].slice(0, 2)
    const notes = [...g.notes].slice(0, 2)

    const noteParts = []
    if (dirNames.length) {
      noteParts.push('研究方向：' + dirNames.slice(0, 8).join('；') + (dirNames.length > 8 ? ` 等${dirNames.length}个` : ''))
    }
    if (planRaw.length) noteParts.push('拟招：' + planRaw.join(' / '))
    if (notes.length) noteParts.push('备注：' + notes.join('；'))
    if (altExams.length) noteParts.push('其他初试组合：' + altExams.join(' 或 '))
    if (g.truncated) noteParts.push(`（该专业共${g.totalDirs || '多于' + dirsList.length}个方向，匿名仅能取首页10条，本行含${dirsList.length}个）`)
    noteParts.push('复试科目以招生单位复试办法为准')

    out.push({
      year,
      school_name: meta.dwmc,
      dwdm: meta.dwdm,
      major_code: g.zydm,
      major_name: clip(clean(g.zymc), LIMITS.major_name),
      mldm: outMldm,
      mlmc: clip(outMlmc, LIMITS.mlmc),
      yjxkdm: clip(clean(g.yjxkdm), LIMITS.yjxkdm),
      yjxkmc: clip(clean(g.yjxkmc), LIMITS.yjxkmc),
      xwlx: g.xwlx,
      xwlxmc: g.xwlxmc,
      dwzymc: clip(clean(g.yxsmc), LIMITS.dwzymc),
      xxfs: g.xxfs,
      initial_exam: clip(exam, LIMITS.initial_exam),
      retest_exam: null,
      retest_note: clip(noteParts.join('｜'), LIMITS.retest_note),
      plan_num: planNum,
      data_source: clip(`研招网${year}硕士专业目录`, LIMITS.data_source),
      direction_count: dirsList.length,
      direction_total: g.truncated ? (g.totalDirs || null) : dirsList.length,
      truncated: !!g.truncated,
      directions: dirsList.map(d => ({
        yxsmc: clean(d.yxsmc || ''),
        yjfxdm: clean(d.yjfxdm || ''),
        yjfxmc: clean(d.yjfxmc || ''),
        xxfs: d.xxfs === '2' ? '非全日制' : '全日制',
        nzsrsstr: clip(clean(d.nzsrsstr || ''), 60),
        initial_exam: clip(collectExamCombos(d)[0] || '', 100),
        exam_combos: collectExamCombos(d).slice(0, 4),
        zybz: clip(clean(d.zybz || ''), 200)
      }))
    })
  }
  return out
}

// ────────────────────────────── 单校抓取与断点 ──────────────────────────────

function batchPaths(opts, tag) {
  const root = path.join(opts.out, tag)
  return {
    root,
    progress: path.join(root, 'progress'),
    schools: path.join(root, 'schools'),
    summary: path.join(root, 'last-run.json'),
    majors: path.join(root, tag + '-majors.json'),
    audit: path.join(root, tag + '-audit.json')
  }
}

async function crawlSchool(ctx, school, { year, tag, batchName, scope }) {
  const p = batchPaths(ctx.opts, tag)
  const progressFile = path.join(p.progress, school.code + '.json')
  const finalFile = path.join(p.schools, school.code + '.json')

  let prog = safeReadJSON(progressFile)
  if (!prog || prog.year !== year || prog.tag !== tag || !prog.mldm) {
    prog = { schema: 'kaoyan-zsml-full-progress/v1', dwdm: school.code, school_name: school.name, year, tag, mldm_scope: scope, meta: null, mldm: {}, done: false, updated_at: null }
  }
  if (prog.done) { prog.done = false; prog.mldm = {} }

  const saveProg = () => { prog.updated_at = new Date().toISOString(); atomicWriteJSON(progressFile, prog) }

  if (!prog.meta || !prog.meta.sign) {
    prog.meta = await resolveSchool(ctx, school)
    saveProg()
  }
  let meta = prog.meta
  const pending = scope.filter(m => !(prog.mldm[m] && prog.mldm[m].done))
  const tSchool = Date.now()
  const reqStart = ctx.stats.requests

  for (const mldm of pending) {
    const t0 = Date.now()
    let majRes
    try {
      majRes = await listMajors(ctx, meta, mldm)
    } catch (e) {
      if (e.isStop) throw e
      // sign 失效（跨天续跑）→ 刷新院校 meta 重试一次
      if (!e.loginRequired && /sign|签名|参数|失效/.test(String(e.message || ''))) {
        meta = await resolveSchool(ctx, school)
        prog.meta = meta
        saveProg()
        majRes = await listMajors(ctx, meta, mldm)
      } else throw e
    }

    const rowResults = []
    const stats = { major_rows: majRes.rows.length, partitions_queried: majRes.partitionsQueried, partitions_truncated: majRes.truncs || [], backfilled_cells: majRes.backfilled || [], direction_truncated: [], skipped_no_exam: [] }
    let directionLoginSkipped = 0
    for (const row of majRes.rows) {
      if (!row || !row.zydm || !row.zymc) continue
      let dirs
      try {
        dirs = await fetchDirections(ctx, meta, row)
      } catch (e) {
        if (e.isStop) throw e
        if (e.loginRequired) {
          if (ctx.cookie) {
            writeStop(ctx, { reason: 'Cookie 已失效或未登录（接口返回请登录）', path: '/rs/yjfxs.do', body: snippet(e.message) })
            throw new StopRunError(ctx.stopInfo)
          }
          directionLoginSkipped++
          dirs = { items: [], total: 0, fetched: 0, truncated: true }
        } else {
          throw e
        }
      }
      rowResults.push({ row, dirs })
    }
    stats.direction_login_skipped = directionLoginSkipped
    const majors = buildMajorsForMldm(meta, year, mldm, rowResults, stats)
    prog.mldm[mldm] = {
      done: true,
      done_at: new Date().toISOString(),
      mldm,
      total_reported: majRes.totalReported,
      stats,
      rows: majors
    }
    saveProg()
    if (!ctx.opts.quiet) {
      const dirCnt = rowResults.reduce((n, r) => n + r.dirs.fetched, 0)
      console.log(`    · ${meta.dwmc} 门类 ${mldm}: 专业行 ${majRes.rows.length} → 标准行 ${majors.length}，方向 ${dirCnt}，截断专业 ${(stats.direction_truncated || []).length}（${fmtDur(Date.now() - t0)}）`)
    }
  }

  // 汇总写学校结果文件
  const allRows = []
  const mldmStats = {}
  for (const m of scope) {
    const e = prog.mldm[m]
    if (e && e.done) {
      allRows.push(...(e.rows || []))
      mldmStats[m] = {
        major_rows: e.stats ? e.stats.major_rows : 0,
        output_rows: (e.rows || []).length,
        total_reported: e.total_reported || 0,
        partitions_queried: e.stats ? e.stats.partitions_queried : 0,
        partitions_truncated: e.stats ? e.stats.partitions_truncated : [],
        backfilled_cells: e.stats ? e.stats.backfilled_cells : [],
        direction_truncated: e.stats ? e.stats.direction_truncated : [],
        skipped_no_exam: e.stats ? e.stats.skipped_no_exam : []
      }
    }
  }
  const out = {
    schema: 'kaoyan-zsml-full/v1',
    dwdm: meta.dwdm,
    school_name: meta.dwmc,
    chsi_school_name: school.name,
    province: school.province || '',
    schId: meta.schId,
    year,
    tag,
    batch_name: batchName,
    mldm_scope: scope,
    anonymous: !ctx.cookie,
    crawled_at: new Date().toISOString(),
    catalog: `${BASE}/dwzy.do?dwdm=${meta.dwdm}`,
    stats: {
      mldm: mldmStats,
      output_rows: allRows.length,
      truncated_majors: allRows.filter(r => r.truncated).length,
      directions: allRows.reduce((n, r) => n + (r.direction_count || 0), 0)
    },
    majors: allRows
  }
  atomicWriteJSON(finalFile, out)
  poolAddRows(ctx, allRows)

  // 进度文件瘦身：仅保留完成状态，数据以 schools/<dwdm>.json 为准
  prog.done = true
  prog.done_at = new Date().toISOString()
  prog.meta = meta
  prog.mldm = {}
  saveProg()

  return { rows: allRows.length, requests: ctx.stats.requests - reqStart, ms: Date.now() - tSchool }
}

// ────────────────────────────── 汇总 / 校验（--merge） ──────────────────────────────

function mergeBatch(opts, tag, batchName, scope, year) {
  const p = batchPaths(opts, tag)
  if (!fs.existsSync(p.schools)) throw new Error('尚无已完成学校输出目录: ' + p.schools)
  const files = fs.readdirSync(p.schools).filter(f => f.endsWith('.json')).sort()
  const records = []
  const truncated = []
  const invalid = []
  const audit = {
    tag, batch_name: batchName, mldm_scope: scope, year,
    generated_at: new Date().toISOString(),
    schools_files: files.length,
    schools_used: 0,
    rows: 0,
    by_mldm: {},
    by_xxfs: {},
    empty: { dwzymc: 0, yjxkdm: 0, yjxkmc: 0, plan_num: 0, initial_exam: 0 },
    clipped: { major_name: 0, initial_exam: 0, retest_note: 0, dwzymc: 0, yjxkmc: 0 },
    truncated_majors: 0,
    truncated_detail: [],
    invalid_rows: [],
    invalid_count: 0,
    unique_keys: 0,
    duplicate_keys: 0
  }
  const seenKeys = new Set()

  for (const f of files) {
    const s = safeReadJSON(path.join(p.schools, f))
    if (!s || s.schema !== 'kaoyan-zsml-full/v1' || !Array.isArray(s.majors)) continue
    if (year && s.year !== year) continue
    if (s.tag && s.tag !== tag) continue
    audit.schools_used++
    for (const m of s.majors) {
      const rec = {
        year: m.year, school_name: m.school_name, dwdm: m.dwdm,
        major_code: m.major_code, major_name: m.major_name,
        initial_exam: m.initial_exam, retest_exam: m.retest_exam,
        retest_note: m.retest_note, plan_num: m.plan_num,
        dwzymc: m.dwzymc, xxfs: m.xxfs,
        mldm: m.mldm, mlmc: m.mlmc, yjxkdm: m.yjxkdm, yjxkmc: m.yjxkmc,
        data_source: m.data_source,
        // 追溯字段（load-enrollments.py 会忽略未知列）
        direction_count: m.direction_count, direction_total: m.direction_total, truncated: !!m.truncated
      }
      const problems = []
      if (!/^\d{2}[0-9A-Za-z]{2,6}$/.test(String(m.major_code || ''))) problems.push('专业代码格式')
      if (!GATE_NAMES[String(m.major_code || '').slice(0, 2)]) problems.push('门类前缀')
      if (!['全日制', '非全日制'].includes(m.xxfs)) problems.push('学习方式')
      if (!m.initial_exam) problems.push('初试科目为空')
      if (!m.major_name) problems.push('专业名称为空')
      if (problems.length) {
        audit.invalid_count++
        if (audit.invalid_rows.length < 50) audit.invalid_rows.push({ dwdm: m.dwdm, major_code: m.major_code, major_name: m.major_name, dwzymc: m.dwzymc, problems })
        continue
      }
      const key = [rec.year, rec.dwdm, rec.major_code, rec.dwzymc, rec.xxfs].join('|')
      if (seenKeys.has(key)) { audit.duplicate_keys++; continue }
      seenKeys.add(key)
      records.push(rec)

      audit.rows++
      audit.by_mldm[rec.mldm] = (audit.by_mldm[rec.mldm] || 0) + 1
      audit.by_xxfs[rec.xxfs] = (audit.by_xxfs[rec.xxfs] || 0) + 1
      if (!rec.dwzymc) audit.empty.dwzymc++
      if (!rec.yjxkdm) audit.empty.yjxkdm++
      if (!rec.yjxkmc) audit.empty.yjxkmc++
      if (rec.plan_num == null) audit.empty.plan_num++
      if (!rec.initial_exam) audit.empty.initial_exam++
      for (const k of Object.keys(audit.clipped)) {
        if (String(rec[k] || '').endsWith('…')) audit.clipped[k]++
      }
      if (rec.truncated) {
        audit.truncated_majors++
        if (audit.truncated_detail.length < 200) {
          audit.truncated_detail.push({
            dwdm: rec.dwdm, school_name: rec.school_name, major_code: rec.major_code, major_name: rec.major_name,
            dwzymc: rec.dwzymc, xxfs: rec.xxfs, direction_count: rec.direction_count, direction_total: rec.direction_total
          })
        }
      }
    }
  }
  audit.unique_keys = audit.rows
  audit.empty_rate = {
    dwzymc: audit.rows ? +(audit.empty.dwzymc / audit.rows).toFixed(4) : 0,
    yjxkdm: audit.rows ? +(audit.empty.yjxkdm / audit.rows).toFixed(4) : 0,
    plan_num: audit.rows ? +(audit.empty.plan_num / audit.rows).toFixed(4) : 0
  }

  atomicWriteJSON(p.majors, records)
  atomicWriteJSON(p.audit, audit)
  return { path: p.majors, auditPath: p.audit, audit, rows: records.length }
}

// ────────────────────────────── 主流程 ──────────────────────────────

function loadSchoolList(opts) {
  if (!fs.existsSync(opts.schoolsFile)) throw new Error('院校清单不存在: ' + opts.schoolsFile)
  const raw = safeReadJSON(opts.schoolsFile)
  if (!Array.isArray(raw)) throw new Error('院校清单格式应为数组: ' + opts.schoolsFile)
  let list = raw.map(x => ({ name: clean(x.name), code: clean(x.code), province: clean(x.province || '') })).filter(x => x.name && x.code)
  if (opts.only.length) {
    const only = new Set(opts.only)
    list = list.filter(x => only.has(x.code))
  }
  return list
}

function writeRunSummary(ctx, extra) {
  try {
    const { tag } = extra
    const p = batchPaths(ctx.opts, tag)
    const out = {
      started_at: ctx.stats.started_at,
      finished_at: new Date().toISOString(),
      duration_ms: Date.now() - new Date(ctx.stats.started_at).getTime(),
      tag: extra.tag,
      batch_name: extra.batchName,
      mldm_scope: extra.scope,
      year: extra.year,
      anonymous: !ctx.cookie,
      options: {
        rate: ctx.opts.rate, retries: ctx.opts.retries, limit: ctx.opts.limit,
        only: ctx.opts.only, force: ctx.opts.force, cookie_set: !!ctx.cookie
      },
      stats: { ...ctx.stats, stop: ctx.stopInfo || null },
      ...extra.extra
    }
    atomicWriteJSON(p.summary, out)
  } catch (e) {
    console.error('[warn] 写运行摘要失败:', e.message)
  }
}

// ────────────────────────────── 截断专项回补（--refetch-truncated） ──────────────────────────────

function recomputeSchoolStats(s) {
  const majors = s.majors || []
  s.stats = s.stats || {}
  s.stats.output_rows = majors.length
  s.stats.truncated_majors = majors.filter(m => m.truncated).length
  s.stats.directions = majors.reduce((n, m) => n + (m.direction_count || 0), 0)
  for (const [m, st] of Object.entries(s.stats.mldm || {})) {
    const rows = majors.filter(r => r.mldm === m)
    if (!st) continue
    st.output_rows = rows.length
    st.direction_truncated = rows.filter(r => r.truncated).map(r => ({
      major_code: r.major_code, major_name: r.major_name, dwzymc: r.dwzymc, xxfs: r.xxfs,
      total: r.direction_total, fetched: r.direction_count
    }))
  }
}

/**
 * 截断专项回补：只对 schools/<dwdm>.json 里 truncated 的专业重取方向并重建其标准行。
 * 登录模式下方向可翻页取全，因此能把匿名分区遗留的截断补齐（并补回原本整行缺失的院系）。
 */
async function refetchTruncated(ctx, opts, tag) {
  const p = batchPaths(opts, tag)
  if (!fs.existsSync(p.schools)) throw new Error('尚无已完成学校输出目录: ' + p.schools)
  const files = fs.readdirSync(p.schools).filter(f => f.endsWith('.json')).sort()
  const only = opts.only.length ? new Set(opts.only) : null
  const summ = {
    tag, cookie_mode: !!ctx.cookie, dry_run: !!opts.dryRun,
    schools_scanned: 0, schools_with_trunc: 0, schools_fixed: 0,
    majors_refetched: 0, rows_before: 0, rows_after: 0, still_truncated_rows: 0,
    failed: [], detail: []
  }

  for (const f of files) {
    const file = path.join(p.schools, f)
    const s = safeReadJSON(file)
    if (!s || s.schema !== 'kaoyan-zsml-full/v1' || !Array.isArray(s.majors)) continue
    if (only && !only.has(s.dwdm)) continue
    summ.schools_scanned++

    const codes = []
    const seen = new Set()
    const push = c => { if (c && !seen.has(c)) { seen.add(c); codes.push(c) } }
    for (const m of s.majors) if (m.truncated) push(m.major_code)
    for (const st of Object.values((s.stats && s.stats.mldm) || {})) {
      for (const t of (st && st.direction_truncated) || []) push(t && t.major_code)
    }
    if (!codes.length) continue
    summ.schools_with_trunc++

    if (opts.dryRun) {
      console.log(`${s.dwdm} ${s.school_name}: 截断专业 ${codes.length} → ${codes.join(',')}`)
      continue
    }

    const meta = { dwdm: s.dwdm, dwmc: s.school_name, schId: s.schId }
    const before = s.majors.length
    let majors = s.majors.slice()
    let refetched = 0
    let failed = false

    for (const code of codes) {
      const sample = majors.find(m => m.major_code === code)
      if (!sample) continue
      const row = {
        zydm: code, zymc: sample.major_name,
        xwlx: sample.xwlx || '', xwlxmc: sample.xwlxmc || '',
        yjxkdm: sample.yjxkdm || '', yjxkmc: sample.yjxkmc || '',
        mldm: sample.mldm || '', mlmc: sample.mlmc || '',
        mxxfs: '', mdwlxs: '', mtydxs: '', mjsggjh: '', mjsxbjh: ''
      }
      let dirs
      try {
        dirs = await fetchDirections(ctx, meta, row)
      } catch (e) {
        if (e.isStop) throw e
        if (e.loginRequired) {
          writeStop(ctx, { reason: 'Cookie 已失效或未登录（接口返回请登录）', path: '/rs/yjfxs.do', body: snippet(e.message) })
          throw new StopRunError(ctx.stopInfo)
        }
        console.error(`  [warn] ${s.dwdm} ${code} 方向重取失败: ${e.message}`)
        failed = true
        continue
      }
      const st = {}
      const newRows = buildMajorsForMldm(meta, s.year, sample.mldm, [{ row, dirs }], st)
      if (!newRows.length) {
        console.error(`  [warn] ${s.dwdm} ${code} 重建后无可落库行，保留原行`)
        failed = true
        continue
      }
      const firstIdx = majors.findIndex(m => m.major_code === code)
      majors = [
        ...majors.slice(0, firstIdx),
        ...newRows,
        ...majors.slice(firstIdx).filter(m => m.major_code !== code)
      ]
      refetched++
      const left = newRows.filter(r => r.truncated).length
      if (left) console.error(`  [warn] ${s.dwdm} ${code} 取回后仍有 ${left} 行截断（方向 ${dirs.fetched}/${dirs.total}）`)
      if (!opts.quiet) {
        console.log(`  · ${s.school_name} ${code} ${sample.major_name}: 方向 ${dirs.fetched}/${dirs.total} → 行 ${newRows.length}`)
      }
    }

    if (!refetched) { if (failed) summ.failed.push(s.dwdm + ' ' + s.school_name); continue }
    s.majors = majors
    recomputeSchoolStats(s)
    s.refetch = {
      at: new Date().toISOString(),
      cookie_mode: true,
      majors_refetched: refetched,
      rows_before: before,
      rows_after: majors.length
    }
    atomicWriteJSON(file, s)
    summ.schools_fixed++
    summ.majors_refetched += refetched
    summ.rows_before += before
    summ.rows_after += majors.length
    summ.still_truncated_rows += majors.filter(m => m.truncated).length
    summ.detail.push({ dwdm: s.dwdm, school_name: s.school_name, majors_refetched: refetched, rows_before: before, rows_after: majors.length, still_truncated: majors.filter(m => m.truncated).length })
    if (failed) summ.failed.push(s.dwdm + ' ' + s.school_name)
    console.log(`[${summ.schools_fixed}] ${s.dwdm} ${s.school_name}: 回补专业 ${refetched}，行 ${before} → ${majors.length}，剩余截断行 ${majors.filter(m => m.truncated).length}（累计请求 ${ctx.stats.requests}）`)
  }

  summ.generated_at = new Date().toISOString()
  summ.requests = ctx.stats.requests
  return summ
}

/**
 * 专业列表截断回补（--repair-cells，匿名可做）：
 * 扫描 schools/*.json 的 stats.mldm[*].partitions_truncated：
 *  - 单元级（含 yjxkdm/xwlx/xxfs）→ 按 zydm 精确枚举补回被匿名分页挡住的专业行，
 *    再抓取这些行的研究方向、重建标准行，按 (major_code, dwzymc, xxfs) 去重追加；
 *  - "分区覆盖不足"/"细分后仍不足" → 重跑该门类分区扫描（含失败分区补扫），补回缺失专业行。
 * 完成后重新计算 stats 并移除已修复的截断记录。
 */
async function repairCells(ctx, opts, tag) {
  const p = batchPaths(opts, tag)
  if (!fs.existsSync(p.schools)) throw new Error('尚无已完成学校输出目录: ' + p.schools)
  const files = fs.readdirSync(p.schools).filter(f => f.endsWith('.json')).sort()
  const only = opts.only.length ? new Set(opts.only) : null
  const summ = {
    tag, dry_run: !!opts.dryRun, generated_at: null,
    schools_scanned: 0, schools_with_trunc: 0, schools_fixed: 0,
    cells_repaired: 0, cells_still_truncated: 0, gap_mldms_fixed: 0,
    rows_added: 0, probes: 0, requests: 0, failed: [], detail: []
  }

  for (const f of files) {
    const file = path.join(p.schools, f)
    const s = safeReadJSON(file)
    if (!s || s.schema !== 'kaoyan-zsml-full/v1' || !Array.isArray(s.majors)) continue
    if (only && !only.has(s.dwdm)) continue
    summ.schools_scanned++

    const cells = []
    const gapMldms = new Set()
    for (const [m, st] of Object.entries((s.stats && s.stats.mldm) || {})) {
      for (const t of (st && st.partitions_truncated) || []) {
        if (!t) continue
        if (t.yjxkdm && t.xwlx && t.xxfs && !t.reason && Number(t.total) > 0) {
          cells.push({ mldm: t.mldm || m, yjxkdm: t.yjxkdm, xwlx: t.xwlx, xxfs: t.xxfs, total: Number(t.total), fetched: Number(t.fetched || 0) })
        } else {
          gapMldms.add(m)
        }
      }
    }
    if (!cells.length && !gapMldms.size) continue
    summ.schools_with_trunc++

    if (opts.dryRun) {
      console.log(`${s.dwdm} ${s.school_name}: 单元截断 ${cells.length} 个${gapMldms.size ? '；待重扫门类 ' + [...gapMldms].join(',') : ''}`)
      for (const c of cells) {
        console.log(`    - 门类${c.mldm} yjxkdm=${c.yjxkdm} xwlx=${c.xwlx} xxfs=${c.xxfs}: total=${c.total} fetched=${c.fetched} 缺${c.total - c.fetched}`)
      }
      continue
    }

    const meta = { dwdm: s.dwdm, dwmc: s.school_name, schId: s.schId }
    const existingKeys = new Set(s.majors.map(m => [m.major_code, m.dwzymc, m.xxfs].join('|')))
    const existingZydm = new Set(s.majors.map(m => m.major_code))
    const added = []
    const addRows = rws => {
      let n = 0
      for (const r of rws) {
        const k = [r.major_code, r.dwzymc, r.xxfs].join('|')
        if (existingKeys.has(k)) continue
        existingKeys.add(k)
        added.push(r)
        n++
      }
      return n
    }
    const rowsFor = async (row, mldm) => {
      let dirs
      try {
        dirs = await fetchDirections(ctx, meta, row)
      } catch (e) {
        if (e.isStop) throw e
        if (e.loginRequired) dirs = { items: [], total: 0, fetched: 0, truncated: true }
        else throw e
      }
      const st = {}
      return buildMajorsForMldm(meta, s.year, mldm, [{ row, dirs }], st)
    }

    const repairedCellKeys = new Set()
    const gapTruncs = new Map()
    const detailCells = []
    let probes = 0
    let stillCells = 0

    for (const c of cells) {
      const need = Math.max(0, c.total - c.fetched)
      const q3 = await dwzysPage(ctx, meta, { mldm: c.mldm, yjxkdm: c.yjxkdm, xwlx: c.xwlx, xxfs: c.xxfs })
      const bf = await backfillCell(ctx, meta, c, q3.rows, need)
      probes += bf.probed
      let addedForCell = 0
      for (const row of bf.rows) addedForCell += addRows(await rowsFor(row, c.mldm))
      const got = bf.rows.length
      if (got >= need) repairedCellKeys.add(`${c.mldm}|${c.yjxkdm}|${c.xwlx}|${c.xxfs}`)
      else stillCells++
      detailCells.push({ mldm: c.mldm, yjxkdm: c.yjxkdm, xwlx: c.xwlx, xxfs: c.xxfs, total: c.total, fetched_before: c.fetched, need, found: got, probed: bf.probed, rows_added: addedForCell })
      if (!opts.quiet) console.log(`  · ${s.school_name} 门类${c.mldm} ${c.yjxkdm}/${c.xwlx}/${c.xxfs}: 缺 ${need} → 补回专业行 ${got}（探测 ${bf.probed} 次，新增标准行 ${addedForCell}）`)
      if (got) poolAddRows(ctx, bf.rows.map(r => ({ zydm: r.zydm })))
    }

    for (const m of gapMldms) {
      let majRes
      try {
        majRes = await listMajors(ctx, meta, m)
      } catch (e) {
        if (e.isStop) throw e
        console.error(`  [warn] ${s.dwdm} 门类${m} 分区重扫失败: ${e.message}`)
        continue
      }
      const missing = majRes.rows.filter(r => r && r.zydm && !existingZydm.has(r.zydm))
      let n = 0
      for (const row of missing) {
        n += addRows(await rowsFor(row, m))
        existingZydm.add(row.zydm)
      }
      gapTruncs.set(m, majRes.truncs || [])
      if (!(majRes.truncs || []).length) summ.gap_mldms_fixed++
      if (!opts.quiet) console.log(`  · ${s.school_name} 门类${m} 分区重扫: total=${majRes.totalReported} 行=${majRes.rows.length}，补回专业 ${missing.length}，新增标准行 ${n}，剩余截断 ${(majRes.truncs || []).length}`)
    }

    const changed = repairedCellKeys.size > 0 || gapTruncs.size > 0 || added.length > 0
    if (!changed) continue

    if (added.length) s.majors.push(...added)
    for (const [m, st] of Object.entries((s.stats && s.stats.mldm) || {})) {
      if (!st) continue
      const old = st.partitions_truncated || []
      st.partitions_truncated = old.filter(t => {
        if (!t) return false
        if (t.yjxkdm && t.xwlx && t.xxfs && !t.reason) {
          return !repairedCellKeys.has(`${t.mldm || m}|${t.yjxkdm}|${t.xwlx}|${t.xxfs}`)
        }
        return !gapTruncs.has(m)
      })
      const nt = gapTruncs.get(m)
      if (nt && nt.length) st.partitions_truncated.push(...nt.map(x => ({ ...x, mldm: x.mldm || m })))
      const bf = detailCells.filter(d => d.mldm === m && d.found > 0)
      if (bf.length) {
        st.backfilled_cells = [
          ...(st.backfilled_cells || []),
          ...bf.map(d => ({ mldm: d.mldm, yjxkdm: d.yjxkdm, xwlx: d.xwlx, xxfs: d.xxfs, total: d.total, fetched_before: d.fetched_before, found: d.found, probed: d.probed }))
        ]
      }
    }
    summ.cells_repaired += [...repairedCellKeys].length
    summ.cells_still_truncated += stillCells
    recomputeSchoolStats(s)
    s.repair = {
      at: new Date().toISOString(),
      rows_added: added.length,
      cells_repaired: [...repairedCellKeys].length,
      cells_still_truncated: stillCells,
      gap_mldms: [...gapMldms]
    }
    atomicWriteJSON(file, s)
    summ.schools_fixed++
    summ.rows_added += added.length
    summ.probes += probes
    summ.detail.push({ dwdm: s.dwdm, school_name: s.school_name, cells: detailCells, gap_mldms: [...gapMldms], rows_added: added.length })
    console.log(`[${summ.schools_fixed}] ${s.dwdm} ${s.school_name}: 单元 ${detailCells.length} 个（仍截断 ${stillCells}），新增标准行 ${added.length}（累计请求 ${ctx.stats.requests}）`)
  }

  summ.generated_at = new Date().toISOString()
  summ.requests = ctx.stats.requests
  return summ
}

async function main() {
  let opts
  try { opts = parseCli(process.argv.slice(2)) } catch (e) { console.error(String(e.message || e)); process.exit(1) }
  if (opts.help) { printHelp(); return }

  let scopeInfo
  try { scopeInfo = resolveScope(opts) } catch (e) { console.error(String(e.message || e)); process.exit(1) }
  const { tag, batchName, scope } = scopeInfo

  // STOP.json 检查
  const sf = stopFile(opts)
  if (fs.existsSync(sf)) {
    const info = safeReadJSON(sf) || {}
    if (!opts.clearStop) {
      console.error('检测到上次运行留下的 STOP 标记（触发反爬/限流停批）：')
      console.error(JSON.stringify(info, null, 2))
      console.error('请确认风险已解除后，用 --clear-stop 清除标记再续跑。')
      process.exit(3)
    }
    try { fs.unlinkSync(sf) } catch (e) { console.error('[warn] 删除 STOP.json 失败:', e.message) }
    console.log('已清除 STOP 标记，继续运行')
  }

  ensureDir(opts.out)
  const ctx = createContext(opts)

  // 截断专项回补（需登录 Cookie；--dry-run 可匿名干跑，只列出待补专业）
  if (opts.refetchTruncated) {
    if (!ctx.cookie && !opts.dryRun) {
      console.error('--refetch-truncated 需要登录 Cookie（--cookie 或环境变量 CHSI_COOKIE）：匿名模式下方向第二页仍被要求登录，无法补回截断。')
      process.exit(1)
    }
    const summ = await refetchTruncated(ctx, opts, tag)
    const resPath = path.join(opts.out, 'refetch-' + tag + '.json')
    atomicWriteJSON(resPath, summ)
    console.log(`\n回补结束：扫描 ${summ.schools_scanned} 所，含截断 ${summ.schools_with_trunc} 所，修复 ${summ.schools_fixed} 所，回补专业 ${summ.majors_refetched} 个`)
    console.log(`  行 ${summ.rows_before} → ${summ.rows_after}，剩余截断行 ${summ.still_truncated_rows}，请求 ${summ.requests}；明细 ${resPath}`)
    if (summ.failed.length) console.log('  失败校/专业: ' + summ.failed.join('、'))
    if (!opts.dryRun) {
      let year = 0
      try {
        const p0 = batchPaths(opts, tag)
        const f0 = fs.readdirSync(p0.schools).filter(x => x.endsWith('.json')).sort()[0]
        const s0 = f0 ? safeReadJSON(path.join(p0.schools, f0)) : null
        if (s0) year = s0.year || 0
      } catch (e) { /* 忽略，仅影响 audit.year 标注 */ }
      try {
        const mergeRes = mergeBatch(opts, tag, batchName, scope, year)
        console.log(`已汇总：${mergeRes.rows} 行 → ${mergeRes.path}；截断专业 ${mergeRes.audit.truncated_majors}，无效行 ${mergeRes.audit.invalid_count}`)
      } catch (e) { console.error('[warn] 汇总失败:', e.message) }
    }
    process.exit(0)
  }

  // 专业列表截断回补（匿名可做：zydm 精确枚举 + 覆盖不足分区重扫）
  if (opts.repairCells) {
    const summ = await repairCells(ctx, opts, tag)
    const resPath = path.join(opts.out, 'repair-' + tag + '.json')
    if (!opts.dryRun) atomicWriteJSON(resPath, summ)
    if (opts.dryRun) {
      console.log(`\n干跑：扫描 ${summ.schools_scanned} 所，含截断学校 ${summ.schools_with_trunc} 所（未修改任何文件）`)
      process.exit(0)
    }
    console.log(`\n单元回补结束：扫描 ${summ.schools_scanned} 所，含截断 ${summ.schools_with_trunc} 所，修复 ${summ.schools_fixed} 所`)
    console.log(`  修复单元 ${summ.cells_repaired} 个，仍截断单元 ${summ.cells_still_truncated} 个，覆盖不足门类修复 ${summ.gap_mldms_fixed} 个，新增标准行 ${summ.rows_added}，探测 ${summ.probes} 次，请求 ${summ.requests}；明细 ${resPath}`)
    if (summ.failed.length) console.log('  失败: ' + summ.failed.join('、'))
    let year = 0
    try {
      const p0 = batchPaths(opts, tag)
      const f0 = fs.readdirSync(p0.schools).filter(x => x.endsWith('.json')).sort()[0]
      const s0 = f0 ? safeReadJSON(path.join(p0.schools, f0)) : null
      if (s0) year = s0.year || 0
    } catch (e) { /* 忽略，仅影响 audit.year 标注 */ }
    try {
      const mergeRes = mergeBatch(opts, tag, batchName, scope, year)
      console.log(`已汇总：${mergeRes.rows} 行 → ${mergeRes.path}；截断专业 ${mergeRes.audit.truncated_majors}，无效行 ${mergeRes.audit.invalid_count}`)
    } catch (e) { console.error('[warn] 汇总失败:', e.message) }
    process.exit(0)
  }

  // 仅汇总模式
  if (opts.merge) {
    let year = opts.year || 0
    if (!year) {
      try { year = await detectCatalogYear(ctx) } catch (e) {
        if (e.isStop) { console.error(e.message); process.exit(3) }
        console.warn('[warn] 年度识别失败，merge 将不按年度过滤:', e.message)
      }
    }
    const res = mergeBatch(opts, tag, batchName, scope, year)
    console.log(`合并完成：${res.rows} 行 → ${res.path}`)
    console.log(`校验报告 → ${res.auditPath}`)
    console.log(`  学校 ${res.audit.schools_used}/${res.audit.schools_files}，无效行 ${res.audit.invalid_count}，重复键 ${res.audit.duplicate_keys}，截断专业 ${res.audit.truncated_majors}`)
    console.log('  分门类:', JSON.stringify(res.audit.by_mldm))
    console.log('  空值率:', JSON.stringify(res.audit.empty_rate), '裁剪:', JSON.stringify(res.audit.clipped))
    process.exit(res.audit.invalid_count ? 2 : 0)
  }

  let schools
  try { schools = loadSchoolList(opts) } catch (e) { console.error(String(e.message || e)); process.exit(1) }
  if (!schools.length) { console.error('筛选后没有待抓学校（检查 --only）'); process.exit(1) }
  const totalInScope = schools.length
  if (opts.limit > 0) schools = schools.slice(0, opts.limit)

  if (opts.dryRun) {
    console.log(JSON.stringify({
      tag, batch_name: batchName, mldm_scope: scope, schools_file: opts.schoolsFile,
      targets: schools.length, target_list_all: totalInScope, out: opts.out,
      rate: opts.rate, anonymous: !ctx.cookie, year: opts.year || '(自动识别)',
      first: schools.slice(0, 5).map(s => `${s.code} ${s.name}`)
    }, null, 2))
    return
  }

  let year
  try { year = await detectCatalogYear(ctx) } catch (e) {
    if (e.isStop) { console.error('停批:', e.message); process.exit(3) }
    console.error(String(e.message || e)); process.exit(1)
  }

  console.log(`== 全量目录爬取  tag=${tag} 门类=[${scope.join(',')}] 年度=${year} 学校=${schools.length}/${totalInScope} 速率=${opts.rate} req/s 模式=${ctx.cookie ? '登录(cookie)' : '匿名(分区)'} ==`)
  console.log(`   输出: ${path.join(opts.out, tag)}`)

  const p = batchPaths(opts, tag)
  ensureDir(p.progress); ensureDir(p.schools)

  let skipped = 0
  let processed = 0
  const failed = []
  const tAll = Date.now()

  for (let i = 0; i < schools.length; i++) {
    const school = schools[i]
    const finalFile = path.join(p.schools, school.code + '.json')
    if (!opts.force && fs.existsSync(finalFile)) {
      const s = safeReadJSON(finalFile)
      if (s && s.schema === 'kaoyan-zsml-full/v1' && s.year === year && s.tag === tag) { skipped++; continue }
    }
    const label = `[${i + 1}/${schools.length}] ${school.code} ${school.name}`
    let lastErr = null
    for (let attempt = 0; attempt < 2; attempt++) {
      try {
        if (attempt > 0) {
          console.error(`  ↻ ${label} 第 ${attempt} 次重试（上次错误: ${lastErr && lastErr.message}）`)
          await sleep(2000)
        }
        const r = await crawlSchool(ctx, school, { year, tag, batchName, scope })
        processed++
        ctx.stats.schools_done++
        console.log(`${label} ✓ 标准行 ${r.rows}，请求 ${r.requests}，${fmtDur(r.ms)}（累计请求 ${ctx.stats.requests}，${fmtDur(Date.now() - tAll)}）`)
        lastErr = null
        break
      } catch (e) {
        if (e.isStop) {
          console.error(`\n[STOP] ${label} 触发停批: ${e.message}`)
          writeRunSummary(ctx, { tag, batchName, scope, year, extra: { processed, skipped, failed, stopped_at_school: school.code } })
          process.exit(3)
        }
        lastErr = e
        if (process.env.DEBUG_STACK) console.error(e.stack || e)
      }
    }
    if (lastErr) {
      ctx.stats.schools_failed++
      failed.push({ dwdm: school.code, name: school.name, error: String(lastErr.message || lastErr) })
      console.error(`${label} ✗ 失败: ${lastErr.message}`)
    }
  }

  const elapsed = Date.now() - tAll
  console.log(`\n抓取结束：本次处理 ${processed} 所，跳过已完成 ${skipped} 所，失败 ${failed.length} 所，用时 ${fmtDur(elapsed)}，累计请求 ${ctx.stats.requests}`)

  // 自动汇总（只在无停批时；有失败校也汇总当前已完成部分）
  let mergeRes = null
  try {
    mergeRes = mergeBatch(opts, tag, batchName, scope, year)
    console.log(`已自动汇总：${mergeRes.rows} 行 → ${mergeRes.path}`)
    console.log(`校验：无效行 ${mergeRes.audit.invalid_count}，重复键 ${mergeRes.audit.duplicate_keys}，截断专业 ${mergeRes.audit.truncated_majors}，空值率 ${JSON.stringify(mergeRes.audit.empty_rate)}`)
  } catch (e) {
    console.error('[warn] 自动汇总失败:', e.message)
  }

  writeRunSummary(ctx, { tag, batchName, scope, year, extra: { processed, skipped, failed, merge: mergeRes ? { rows: mergeRes.rows, invalid: mergeRes.audit.invalid_count, truncated: mergeRes.audit.truncated_majors } : null } })

  if (failed.length) {
    console.log(`失败学校（重跑自动续爬）：${failed.map(f => f.dwdm + ' ' + f.name).join('、')}`)
    process.exit(2)
  }
  process.exit(0)
}

main().catch(e => {
  if (e && e.isStop) { console.error('停批:', e.message); process.exit(3) }
  console.error(e && e.stack ? e.stack : e)
  process.exit(1)
})
