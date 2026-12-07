import { onBeforeUnmount, ref } from 'vue'

/**
 * 移动端草稿持久化（AC-CORE-004）。
 *
 * 设计要点：
 * 1. 草稿一律写入 localStorage，key 由 `ownerId + docId` 共同决定，
 *    不同用户 / 不同文档之间物理隔离，绝不串用。
 * 2. 读取时再做一次身份校验（草稿内记录的 ownerId/docId 必须与当前一致），
 *    防止 localStorage 被历史数据污染或人工改写后串到别人文档。
 * 3. 自动保存走 800ms 防抖；保存成功后必须调用 `clear()` 清除草稿。
 * 4. 所有 localStorage 访问都做了异常兜底（隐私模式 / 配额满 / 被禁用），
 *    失败只提示，不影响主流程。
 */

export interface KbDraftPayload {
  title: string
  content: string
  /** 草稿基于的服务端文档版本，用于恢复时判断服务端是否已变更 */
  baseVersion: number
}

export interface StoredKbDraft extends KbDraftPayload {
  schema: 1
  ownerId: string
  docId: string
  savedAt: string
}

const DRAFT_PREFIX = 'xiaozhaios.kb.draft.v1'

/** 草稿 key：`xiaozhaios.kb.draft.v1:<ownerId>:<docId>`（做 URI 编码避免分隔符冲突） */
export function kbDraftKey(ownerId: string, docId: string): string {
  return `${DRAFT_PREFIX}:${encodeURIComponent(ownerId)}:${encodeURIComponent(docId)}`
}

export type DraftReadStatus = 'restored' | 'absent' | 'corrupt' | 'identity-mismatch'

export interface DraftReadResult {
  status: DraftReadStatus
  draft: StoredKbDraft | null
}

/** 读取当前用户 + 当前文档的草稿；任何异常都降级为「无草稿」而不是抛错 */
export function readKbDraft(ownerId: string, docId: string): DraftReadResult {
  if (!ownerId || !docId) return { status: 'absent', draft: null }

  let raw: string | null = null
  try {
    raw = window.localStorage.getItem(kbDraftKey(ownerId, docId))
  } catch {
    return { status: 'absent', draft: null }
  }
  if (!raw) return { status: 'absent', draft: null }

  try {
    const parsed = JSON.parse(raw) as Partial<StoredKbDraft>
    const validShape =
      parsed !== null &&
      typeof parsed === 'object' &&
      parsed.schema === 1 &&
      typeof parsed.ownerId === 'string' &&
      typeof parsed.docId === 'string' &&
      typeof parsed.title === 'string' &&
      typeof parsed.content === 'string' &&
      typeof parsed.baseVersion === 'number' &&
      typeof parsed.savedAt === 'string'
    if (!validShape) return { status: 'corrupt', draft: null }

    // 身份二次校验：key 对得上还不够，草稿本身也必须属于当前用户与当前文档
    if (parsed.ownerId !== ownerId || parsed.docId !== docId) {
      return { status: 'identity-mismatch', draft: null }
    }
    return { status: 'restored', draft: parsed as StoredKbDraft }
  } catch {
    return { status: 'corrupt', draft: null }
  }
}

/** 写入草稿；返回落盘的记录（失败返回 null，由调用方提示） */
export function writeKbDraft(ownerId: string, docId: string, payload: KbDraftPayload): StoredKbDraft | null {
  if (!ownerId || !docId) return null
  const record: StoredKbDraft = {
    schema: 1,
    ownerId,
    docId,
    title: payload.title,
    content: payload.content,
    baseVersion: payload.baseVersion,
    savedAt: new Date().toISOString()
  }
  try {
    window.localStorage.setItem(kbDraftKey(ownerId, docId), JSON.stringify(record))
    return record
  } catch {
    return null
  }
}

/** 清除草稿（保存成功 / 用户主动放弃 / 删除文档时调用） */
export function clearKbDraft(ownerId: string, docId: string): void {
  if (!ownerId || !docId) return
  try {
    window.localStorage.removeItem(kbDraftKey(ownerId, docId))
  } catch {
    // localStorage 不可用时无需处理：本来也没写进去
  }
}

export interface DraftKey {
  ownerId: string
  docId: string
}

/**
 * 「最后打开的文档」记忆的存储键。
 *
 * 修复背景（P0 定点开发 AC-CORE-004）：草稿本身已能持久化，但用户刷新或从
 * 其它页面返回 /kb 时，页面处于「未选中文档」的空状态，需要再点一次文档才能
 * 看到草稿——验收原文要求「返回后草稿仍可编辑」。这里按 ownerId 记住最后
 * 打开的 docId，KbView 挂载时若没有 ?docId 就自动重开它。
 */
export function lastDocKey(ownerId: string): string {
  return `xiaozhaios.kb.lastDoc.v1:${ownerId}`
}

/** 记住某用户最后打开的文档。ownerId/docId 任一为空则忽略。 */
export function rememberLastDocument(ownerId: string, docId: string): void {
  if (!ownerId || !docId) return
  try {
    window.localStorage.setItem(lastDocKey(ownerId), docId)
  } catch {
    // localStorage 不可用时忽略：只影响「自动重开」体验，不影响草稿本身
  }
}

/** 读取某用户最后打开的文档 ID；没有则返回 null。 */
export function recallLastDocument(ownerId: string): string | null {
  if (!ownerId) return null
  try {
    const value = window.localStorage.getItem(lastDocKey(ownerId))
    return value && value.trim() ? value.trim() : null
  } catch {
    return null
  }
}

/** 清除「最后打开文档」记忆（删除该文档时调用，避免下次自动重开已删文档）。 */
export function forgetLastDocument(ownerId: string, docId?: string): void {
  if (!ownerId) return
  try {
    if (!docId) {
      window.localStorage.removeItem(lastDocKey(ownerId))
      return
    }
    // 只有当记忆里存的正是这篇文档时才清，避免误删其它文档的记忆
    if (window.localStorage.getItem(lastDocKey(ownerId)) === docId) {
      window.localStorage.removeItem(lastDocKey(ownerId))
    }
  } catch {
    // 忽略
  }
}

export interface UseDraftAutosaveOptions {
  /** 防抖时长，默认 800ms */
  debounceMs?: number
  /** 当前正在编辑的目标；无文档时返回 null（不写草稿） */
  resolveKey: () => DraftKey | null
  /** 组装要保存的草稿内容 */
  buildPayload: () => KbDraftPayload | null
  /** 当前编辑内容是否与最后一次服务端状态不同 */
  isDirty: () => boolean
  onSaved?: (draft: StoredKbDraft) => void
  onCleared?: () => void
  onError?: (message: string) => void
}

export type DraftSaveState = 'idle' | 'pending' | 'saved' | 'error'

/**
 * 草稿自动保存：800ms 防抖写 localStorage；内容回到服务端状态时自动清除草稿；
 * 组件卸载（路由切换 / 关闭页面）前强制落盘一次，避免「切页就丢」。
 */
export function useDraftAutosave(options: UseDraftAutosaveOptions) {
  const debounceMs = options.debounceMs ?? 800
  const state = ref<DraftSaveState>('idle')
  const savedAt = ref('')
  let timer: number | undefined
  let disposed = false

  function cancelTimer(): void {
    if (timer !== undefined) {
      window.clearTimeout(timer)
      timer = undefined
    }
  }

  /** 立即落盘（或在不脏时清除草稿），返回实际写入的记录 */
  function saveNow(): StoredKbDraft | null {
    cancelTimer()
    const key = options.resolveKey()
    if (!key || !key.ownerId || !key.docId) {
      state.value = 'idle'
      return null
    }
    if (!options.isDirty()) {
      clearKbDraft(key.ownerId, key.docId)
      state.value = 'idle'
      savedAt.value = ''
      options.onCleared?.()
      return null
    }
    const payload = options.buildPayload()
    if (!payload) return null
    const record = writeKbDraft(key.ownerId, key.docId, payload)
    if (!record) {
      state.value = 'error'
      options.onError?.('草稿保存失败：浏览器本地存储不可用（可能是隐私模式或存储已满）')
      return null
    }
    state.value = 'saved'
    savedAt.value = record.savedAt
    options.onSaved?.(record)
    return record
  }

  /** 内容变更后调用：防抖 800ms 自动保存 */
  function schedule(): void {
    if (disposed) return
    cancelTimer()
    state.value = 'pending'
    timer = window.setTimeout(() => {
      timer = undefined
      saveNow()
    }, debounceMs)
  }

  /** 切换文档 / 保存失败 / 冲突时立即落盘，保证草稿不丢 */
  function flush(): StoredKbDraft | null {
    return saveNow()
  }

  /** 保存成功或用户主动放弃时清除草稿 */
  function clear(): void {
    cancelTimer()
    const key = options.resolveKey()
    if (key && key.ownerId && key.docId) {
      clearKbDraft(key.ownerId, key.docId)
    }
    state.value = 'idle'
    savedAt.value = ''
  }

  onBeforeUnmount(() => {
    disposed = true
    saveNow()
  })

  return { state, savedAt, schedule, flush, clear }
}
