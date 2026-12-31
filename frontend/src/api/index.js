import axios from 'axios'
import { ElMessage } from 'element-plus'
import router from '../router'

const request = axios.create({ baseURL: '/api', timeout: 15000 })

/** 并发请求共享同一次刷新，避免重复刷新令牌 */
let refreshing = null

function refreshAccessToken() {
  const refreshToken = localStorage.getItem('refreshToken')
  if (!refreshToken) {
    return Promise.reject(new Error('no refresh token'))
  }
  if (!refreshing) {
    refreshing = axios
      .post('/api/auth/refresh', { refreshToken })
      .then(res => {
        const data = res.data?.data
        if (!data?.token) {
          throw new Error('refresh failed')
        }
        localStorage.setItem('token', data.token)
        localStorage.setItem('refreshToken', data.refreshToken)
        localStorage.setItem('user', JSON.stringify(data.user))
        return data.token
      })
      .finally(() => {
        refreshing = null
      })
  }
  return refreshing
}

function clearLogin() {
  localStorage.removeItem('token')
  localStorage.removeItem('refreshToken')
  localStorage.removeItem('user')
}

request.interceptors.request.use(config => {
  const token = localStorage.getItem('token')
  if (token) config.headers.Authorization = `Bearer ${token}`
  return config
})

request.interceptors.response.use(
  res => {
    // 二进制下载（Excel 等）直接返回原始数据
    if (res.config?.responseType === 'blob') {
      return res.data
    }
    const body = res.data
    if (body && body.code !== undefined && body.code !== 0) {
      ElMessage.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message))
    }
    return body ? body.data : null
  },
  async err => {
    const status = err.response?.status
    const cfg = err.config
    const isAuthApi = cfg?.url?.includes('/auth/login')
      || cfg?.url?.includes('/auth/register')
      || cfg?.url?.includes('/auth/refresh')

    // 访问令牌过期：尝试用刷新令牌换新令牌并重放原请求（仅一次）
    if (status === 401 && cfg && !cfg._retry && !isAuthApi) {
      cfg._retry = true
      try {
        const token = await refreshAccessToken()
        cfg.headers = cfg.headers || {}
        cfg.headers.Authorization = `Bearer ${token}`
        return request(cfg)
      } catch (e) {
        // 刷新失败，走下面的登出流程
      }
    }

    const msg = err.response?.data?.message || err.message
    if (status === 401) {
      clearLogin()
      ElMessage.error('登录已过期，请重新登录')
      if (router.currentRoute.value.path !== '/login') {
        router.push('/login')
      }
    } else if (status === 403) {
      ElMessage.error('没有权限执行该操作')
    } else {
      ElMessage.error(msg || '网络异常，请稍后重试')
    }
    return Promise.reject(err)
  }
)

export default request
