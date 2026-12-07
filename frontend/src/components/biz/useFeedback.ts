import { ref } from 'vue'
import { ApiError } from '@/api/http'

export type FeedbackKind = 'info' | 'ok' | 'error'

export interface FeedbackItem {
  id: number
  kind: FeedbackKind
  text: string
}

let feedbackSeq = 0

/**
 * 轻量全局反馈（右上角 toast）。业务视图通过 describeError 把 ApiError
 * 的 message / code / traceId 统一展开，避免把后端错误吞掉。
 */
export function useFeedback() {
  const items = ref<FeedbackItem[]>([])

  function dismiss(id: number) {
    items.value = items.value.filter((item) => item.id !== id)
  }

  function push(kind: FeedbackKind, text: string) {
    const id = ++feedbackSeq
    items.value = [...items.value, { id, kind, text }]
    window.setTimeout(() => dismiss(id), kind === 'error' ? 9000 : 5000)
  }

  function clear() {
    items.value = []
  }

  return { items, push, dismiss, clear }
}

/** 把任意异常转成可读文案，保留后端错误码与 traceId 便于排查。 */
export function describeError(err: unknown): string {
  if (err instanceof ApiError) {
    const parts = [err.message || '请求失败']
    parts.push(`错误码 ${err.code}`)
    if (err.traceId) {
      parts.push(`traceId ${err.traceId}`)
    }
    if (err.retryable) {
      parts.push('可重试')
    }
    return parts.join(' · ')
  }
  if (err instanceof Error) {
    return err.message
  }
  return String(err)
}
