import axios, { AxiosError, type AxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import type { ApiResult } from '@/types/api'

type ClientKind = 'public' | 'user' | 'admin'

const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 15000,
})

function getToken(kind: ClientKind) {
  if (kind === 'public') return undefined
  const key = kind === 'user' ? 'local-life:user' : 'local-life:admin'
  try {
    const session = JSON.parse(localStorage.getItem(key) || '{}') as { token?: string }
    return session.token
  } catch {
    return undefined
  }
}

export async function request<T>(
  config: AxiosRequestConfig,
  kind: ClientKind = 'public',
): Promise<T> {
  const token = getToken(kind)
  const headers = { ...config.headers } as Record<string, string>

  if (token) {
    headers[kind === 'admin' ? 'token' : 'authentication'] = token
  }

  try {
    const response = await api.request<ApiResult<T>>({ ...config, headers })
    if (response.data.code !== 1) {
      throw new Error(response.data.msg || '请求未成功')
    }
    return response.data.data
  } catch (error) {
    const axiosError = error as AxiosError<ApiResult<unknown>>
    const message =
      axiosError.response?.data?.msg ||
      (error instanceof Error ? error.message : '网络请求失败，请稍后重试')

    if (axiosError.response?.status === 401 || message.includes('登录')) {
      localStorage.removeItem(kind === 'admin' ? 'local-life:admin' : 'local-life:user')
    }
    ElMessage.error(message)
    throw error
  }
}

export function assetUrl(url?: string) {
  if (!url) return ''
  if (/^https?:\/\//.test(url) || url.startsWith('data:')) return url
  const base = import.meta.env.VITE_ASSET_BASE_URL || ''
  return `${base}${url}`
}
