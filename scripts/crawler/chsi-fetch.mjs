// 带重试与超时的抓取工具（研招网等站点偶发超时）
export const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36'

export async function fetchText(url, opts = {}) {
  const { method = 'GET', headers = {}, body, retries = 4, timeout = 15000 } = opts
  let lastErr
  for (let i = 0; i < retries; i++) {
    const c = new AbortController()
    const timer = setTimeout(() => c.abort(), timeout)
    try {
      const r = await fetch(url, {
        method, body,
        headers: { 'User-Agent': UA, ...headers },
        signal: c.signal
      })
      clearTimeout(timer)
      const text = await r.text()
      return { status: r.status, text }
    } catch (e) {
      clearTimeout(timer)
      lastErr = e
      await new Promise(res => setTimeout(res, 600 * (i + 1)))
    }
  }
  throw lastErr
}

export const sleep = ms => new Promise(r => setTimeout(r, ms))
