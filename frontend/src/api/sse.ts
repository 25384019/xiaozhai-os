import { ApiError, getAccessToken } from './http'
import type { ErrorResponse, SseEventMessage } from './types'

export interface SseSubscribeOptions {
  lastEventId?: string
  signal?: AbortSignal
  onEvent: (event: SseEventMessage) => void
  onError?: (err: unknown) => void
  onDone?: () => void
}

/**
 * Fetch-based SSE client for authenticated `text/event-stream` endpoints
 * (Chat streaming & TaskRun event streaming).
 * Strictly avoids native EventSource so Bearer Token & Last-Event-ID headers are supported.
 */
export async function subscribeSse(url: string, options: SseSubscribeOptions): Promise<void> {
  const headers = new Headers({
    Accept: 'text/event-stream'
  })

  const token = getAccessToken()
  if (token) {
    headers.set('Authorization', `Bearer ${token}`)
  }
  if (options.lastEventId) {
    headers.set('Last-Event-ID', options.lastEventId)
  }

  try {
    const response = await fetch(url, {
      method: 'GET',
      headers,
      signal: options.signal,
      cache: 'no-store'
    })

    if (!response.ok) {
      const traceId = response.headers.get('X-Trace-Id') || ''
      let errBody: ErrorResponse | null = null
      try {
        errBody = (await response.json()) as ErrorResponse
      } catch {
        errBody = null
      }
      throw new ApiError(
        response.status,
        errBody || {
          code: `SSE_HTTP_${response.status}`,
          message: response.statusText || 'SSE 连接失败',
          traceId,
          retryable: response.status >= 500
        }
      )
    }

    if (!response.body) {
      throw new Error('SSE 响应体为空')
    }

    const reader = response.body.getReader()
    const decoder = new TextDecoder('utf-8')
    let buffer = ''

    let currentId: string | undefined
    let currentEvent = 'message'
    let dataLines: string[] = []

    const flushEvent = () => {
      if (dataLines.length === 0) {
        currentId = undefined
        currentEvent = 'message'
        return
      }
      options.onEvent({
        id: currentId,
        event: currentEvent,
        data: dataLines.join('\n')
      })
      currentId = undefined
      currentEvent = 'message'
      dataLines = []
    }

    while (true) {
      const { value, done } = await reader.read()
      if (done) {
        break
      }
      buffer += decoder.decode(value, { stream: true })
      const lines = buffer.split(/\r?\n/)
      buffer = lines.pop() ?? ''

      for (const line of lines) {
        if (line === '') {
          flushEvent()
        } else if (line.startsWith(':')) {
          // SSE heartbeat comment
          continue
        } else if (line.startsWith('id:')) {
          currentId = line.slice(3).trim()
        } else if (line.startsWith('event:')) {
          currentEvent = line.slice(6).trim() || 'message'
        } else if (line.startsWith('data:')) {
          dataLines.push(line.slice(5).trimStart())
        }
      }
    }

    if (buffer.trim().length > 0 && buffer.startsWith('data:')) {
      dataLines.push(buffer.slice(5).trimStart())
    }
    flushEvent()
    options.onDone?.()
  } catch (err) {
    if (options.signal?.aborted) {
      options.onDone?.()
      return
    }
    options.onError?.(err)
  }
}
