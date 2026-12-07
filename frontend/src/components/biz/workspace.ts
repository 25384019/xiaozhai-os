import { ref } from 'vue'
import { http } from '@/api/http'
import type { CursorPage, FileObject } from '@/api/types'

const STORAGE_KEY = 'xiaozhaios_workspace_id'

/** Worker-Core 在 GET /files 上追加了顶层 workspaceId（additive，缺失时回落到 items[0]） */
interface FileListProbe extends CursorPage<FileObject> {
  workspaceId?: string
}

/**
 * 文件工作区 ID 解析。
 * `POST /files/upload` 需要 workspaceId，但后端没有「列出工作区」的接口，
 * 因此先尝试从列表顶层/已有文件里探测，探测不到则由用户手动填写并缓存。
 */
const workspaceId = ref<string>('')

function readStored(): string {
  try {
    return localStorage.getItem(STORAGE_KEY) ?? ''
  } catch {
    return ''
  }
}

export function useWorkspace() {
  function setWorkspaceId(id: string) {
    const trimmed = id.trim()
    workspaceId.value = trimmed
    try {
      if (trimmed) {
        localStorage.setItem(STORAGE_KEY, trimmed)
      } else {
        localStorage.removeItem(STORAGE_KEY)
      }
    } catch {
      // localStorage 不可用时仅保留内存态
    }
  }

  async function ensureWorkspace(): Promise<string> {
    if (workspaceId.value) return workspaceId.value
    const stored = readStored()
    if (stored) {
      workspaceId.value = stored
      return stored
    }
    try {
      const page = await http.get<FileListProbe>('/api/v1/files?limit=1')
      const detected = page.workspaceId || page.items?.[0]?.workspaceId || ''
      if (detected) {
        setWorkspaceId(detected)
        return workspaceId.value
      }
    } catch {
      // 探测失败不阻断页面，由调用方提示手动填写
    }
    return ''
  }

  return { workspaceId, ensureWorkspace, setWorkspaceId }
}
