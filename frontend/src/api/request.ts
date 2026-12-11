import axios, { type AxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import router from '@/router'

declare module 'axios' {
  export interface AxiosRequestConfig {
    silent?: boolean
  }
}

export interface ApiResult<T = unknown> {
  code: number
  message: string
  data: T
  timestamp: number
}

export interface PageResult<T = unknown> {
  records: T[]
  total: number
  pageNum: number
  pageSize: number
}

const service = axios.create({
  baseURL: '/api/v1',
  timeout: 15000
})

let handling401 = false

function handleUnauthorized(message?: string) {
  const authStore = useAuthStore()
  authStore.clearAuth()
  if (!handling401) {
    handling401 = true
    ElMessage.warning(message || '登录已过期，请重新登录')
    if (router.currentRoute.value.path !== '/login') {
      router.replace({
        path: '/login',
        query: { redirect: router.currentRoute.value.fullPath }
      })
    }
    setTimeout(() => {
      handling401 = false
    }, 1500)
  }
}

service.interceptors.request.use(
  (config) => {
    const authStore = useAuthStore()
    if (authStore.token) {
      config.headers = config.headers || {}
      config.headers.Authorization = `Bearer ${authStore.token}`
    }
    return config
  },
  (error) => Promise.reject(error)
)

service.interceptors.response.use(
  (response) => {
    if (response.config.responseType === 'blob' || response.data instanceof Blob) {
      return response
    }
    const res = response.data as ApiResult
    if (res && typeof res.code === 'number' && res.code !== 200) {
      if (res.code === 401) {
        handleUnauthorized(res.message)
      } else if (!response.config.silent) {
        ElMessage.error(res.message || '请求失败')
      }
      return Promise.reject(new Error(res.message || 'Request error'))
    }
    return response
  },
  async (error) => {
    const status = error?.response?.status
    let msg = error?.response?.data?.message || error?.message || '网络请求异常'
    let payloadCode = error?.response?.data?.code

    if (error?.response?.data instanceof Blob) {
      try {
        const text = await error.response.data.text()
        const parsed = JSON.parse(text) as Partial<ApiResult>
        if (parsed?.message) {
          msg = parsed.message
        }
        payloadCode = parsed?.code
      } catch {
        // Non-JSON error blob
      }
    }

    if (status === 401 || payloadCode === 401) {
      // Do not trigger redirect loop when login itself returns 401
      if (error?.config?.url?.includes('/auth/login')) {
        ElMessage.error(msg)
      } else if (!error?.config?.silent) {
        handleUnauthorized(msg)
      }
    } else if (!error?.config?.silent) {
      ElMessage.error(msg)
    }
    return Promise.reject(error)
  }
)

export async function request<T>(config: AxiosRequestConfig): Promise<T> {
  const response = await service.request<ApiResult<T>>(config)
  return response.data.data
}

export function extractDispositionFilename(disposition?: string, fallback = 'download.bin'): string {
  if (!disposition) {
    return fallback
  }
  const utf8Match = disposition.match(/filename\*=UTF-8''([^;]+)/i)
  if (utf8Match?.[1]) {
    try {
      return decodeURIComponent(utf8Match[1].trim().replace(/^"|"$/g, ''))
    } catch {
      return utf8Match[1].trim()
    }
  }
  const plainMatch = disposition.match(/filename="([^"]+)"|filename=([^;]+)/i)
  const raw = plainMatch?.[1] || plainMatch?.[2]
  if (raw) {
    return raw.trim().replace(/^"|"$/g, '')
  }
  return fallback
}

export async function downloadBlob(config: AxiosRequestConfig, fallbackFilename: string): Promise<void> {
  const response = await service.request<Blob>({
    ...config,
    responseType: 'blob'
  })
  const disposition = response.headers['content-disposition'] as string | undefined
  const filename = extractDispositionFilename(disposition, fallbackFilename)
  const blobUrl = URL.createObjectURL(response.data)
  try {
    const link = document.createElement('a')
    link.href = blobUrl
    link.download = filename
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
  } finally {
    URL.revokeObjectURL(blobUrl)
  }
}

export default service
