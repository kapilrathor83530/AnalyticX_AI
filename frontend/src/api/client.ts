import axios from 'axios'
import { authService } from '../services/authService'

export function resolveApiBaseUrl(rawUrl: string | undefined = import.meta.env.VITE_API_URL): string {
  const trimmed = (rawUrl || '').trim().replace(/\/+$/, '')
  if (!trimmed) {
    return '/api/v1'
  }
  if (trimmed.endsWith('/api/v1') || trimmed.endsWith('/api')) {
    return trimmed
  }
  return `${trimmed}/api/v1`
}

export const API_BASE_URL = resolveApiBaseUrl()

export const api = axios.create({
  baseURL: API_BASE_URL,
  timeout: 120000,
})

api.interceptors.request.use((config) => {
  const token = authService.getToken()
  if (token) {
    config.headers = config.headers || {}
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

api.interceptors.response.use(
  (response) => response,
  (error) => {
    if (error?.response?.status === 401) {
      // Clear invalid, revoked, or expired token
      authService.clearToken()

      // Only redirect if not already on an authentication or public landing page
      const path = window.location.pathname
      if (path !== '/login' && path !== '/register' && path !== '/reset-password' && path !== '/') {
        window.location.href = '/login?expired=true'
      }
    }
    return Promise.reject(error)
  },
)

export function getErrorMessage(error: unknown): string {
  if (axios.isAxiosError(error)) {
    return error.response?.data?.detail || error.message
  }
  if (error instanceof Error) {
    return error.message
  }
  return 'Unknown error'
}
