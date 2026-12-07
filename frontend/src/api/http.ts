import type { ErrorResponse } from './types'

const TOKEN_STORAGE_KEY = 'xiaozhaios_access_token'

export function getAccessToken(): string | null {
  return localStorage.getItem(TOKEN_STORAGE_KEY)
}

export function setAccessToken(token: string | null): void {
  if (token) {
    localStorage.setItem(TOKEN_STORAGE_KEY, token)
  } else {
    localStorage.removeItem(TOKEN_STORAGE_KEY)
  }
}

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly traceId: string
  readonly retryable: boolean
  readonly retryAfterSeconds?: number | null
  readonly userAction?: string | null
  readonly details?: Record<string, unknown> | null

  constructor(status: number, err: ErrorResponse) {
    super(err.message || `HTTP ${status}`)
    this.name = 'ApiError'
    this.status = status
    this.code = err.code || 'HTTP_ERROR'
    this.traceId = err.traceId || ''
    this.retryable = Boolean(err.retryable)
    this.retryAfterSeconds = err.retryAfterSeconds
    this.userAction = err.userAction
    this.details = err.details
  }
}

export interface RequestOptions extends Omit<RequestInit, 'body'> {
  body?: unknown
  idempotencyKey?: string
  skipAuth?: boolean
}

let unauthorizedHandler: (() => void) | null = null

export function registerUnauthorizedHandler(handler: () => void): void {
  unauthorizedHandler = handler
}

export async function httpRequest<T>(url: string, options: RequestOptions = {}): Promise<T> {
  const { body, idempotencyKey, skipAuth, headers: customHeaders, ...rest } = options

  const headers = new Headers(customHeaders)
  if (!skipAuth) {
    const token = getAccessToken()
    if (token) {
      headers.set('Authorization', `Bearer ${token}`)
    }
  }
  if (idempotencyKey) {
    headers.set('Idempotency-Key', idempotencyKey)
  }

  let fetchBody: BodyInit | undefined
  if (body instanceof FormData) {
    fetchBody = body
  } else if (body !== undefined) {
    headers.set('Content-Type', 'application/json')
    fetchBody = JSON.stringify(body)
  }

  const response = await fetch(url, {
    ...rest,
    headers,
    body: fetchBody
  })

  if (response.status === 401 && !skipAuth) {
    setAccessToken(null)
    if (unauthorizedHandler) {
      unauthorizedHandler()
    }
  }

  if (!response.ok) {
    const traceId = response.headers.get('X-Trace-Id') || ''
    let parsed: ErrorResponse | null = null
    try {
      parsed = (await response.json()) as ErrorResponse
    } catch {
      parsed = null
    }
    throw new ApiError(
      response.status,
      parsed || {
        code: `HTTP_${response.status}`,
        message: response.statusText || '请求失败',
        traceId,
        retryable: response.status >= 500
      }
    )
  }

  if (response.status === 204) {
    return undefined as T
  }

  const contentType = response.headers.get('Content-Type') || ''
  if (contentType.includes('application/json')) {
    return (await response.json()) as T
  }
  return (await response.text()) as unknown as T
}

export const http = {
  get: <T>(url: string, options?: RequestOptions) =>
    httpRequest<T>(url, { ...options, method: 'GET' }),
  post: <T>(url: string, body?: unknown, options?: RequestOptions) =>
    httpRequest<T>(url, { ...options, method: 'POST', body }),
  put: <T>(url: string, body?: unknown, options?: RequestOptions) =>
    httpRequest<T>(url, { ...options, method: 'PUT', body }),
  patch: <T>(url: string, body?: unknown, options?: RequestOptions) =>
    httpRequest<T>(url, { ...options, method: 'PATCH', body }),
  delete: <T>(url: string, options?: RequestOptions) =>
    httpRequest<T>(url, { ...options, method: 'DELETE' })
}
