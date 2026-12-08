<script setup lang="ts">
import { requestGlassConfirmation } from '@/components/xiaozhai-ui/glassConfirmation'
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassSearch from '@/components/xiaozhai-ui/GlassSearch.vue'
import GlassUpload from '@/components/xiaozhai-ui/GlassUpload.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import PrecisionSegmented from '@/components/xiaozhai-ui/PrecisionSegmented.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import { computed, defineAsyncComponent, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ApiError, http } from '@/api/http'
import type { CitationSnippet, CursorPage, KbBase, KbDocument, KbFolder, UserProfile } from '@/api/types'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import GlassMenu from '@/components/xiaozhai-ui/GlassMenu.vue'
import GlassTooltip from '@/components/xiaozhai-ui/GlassTooltip.vue'
import MarkdownPreview from '@/components/biz/MarkdownPreview.vue'
import StatusPill from '@/components/biz/StatusPill.vue'

// 编辑器（Crepe）与图谱（G6）体积较大，按需异步加载：
// - 编辑器只在打开文档时拉取；
// - 图谱只在切到「知识图谱」页签时拉取，避免拖慢知识库首屏。
const MarkdownEditor = defineAsyncComponent(() => import('@/components/biz/MarkdownEditor.vue'))
const KnowledgeGraph = defineAsyncComponent(() => import('@/components/biz/KnowledgeGraph.vue'))
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import { fileBaseName } from '@/components/biz/format'
import {
  clearKbDraft,
  forgetLastDocument,
  readKbDraft,
  recallLastDocument,
  rememberLastDocument,
  useDraftAutosave
} from '@/components/biz/useDraft'
import { useAuthStore } from '@/stores/auth'
import '@/components/biz/biz.css'

interface FolderNode extends KbFolder {
  depth: number
}

interface KbSearchResponse {
  indexStatus: 'HEALTHY' | 'DEGRADED' | 'REBUILDING'
  items: CitationSnippet[]
}

const feedback = useFeedback()
const route = useRoute()

const bases = ref<KbBase[]>([])
const activeKbId = ref('')
let folderRequest = 0
let documentListRequest = 0
let documentRequest = 0
const folders = ref<KbFolder[]>([])
const documents = ref<KbDocument[]>([])
const activeFolderId = ref('')
const activeDoc = ref<KbDocument | null>(null)
const editorTitle = ref('')
const editorContent = ref('')
const editorVersion = ref(0)
const editorMode = ref<'edit' | 'preview' | 'graph'>('edit')
const loading = ref(false)
const saving = ref(false)
const importing = ref(false)
const deletingDocId = ref('')
const conflictText = ref('')

// ---- 移动端草稿持久化（AC-CORE-004）：状态与自动保存 ----
const authStore = useAuthStore()
/** 当前用户 ID：草稿 key 的组成部分，不同用户绝不串用 */
const ownerId = ref(authStore.user?.userId ?? '')
const draftRestored = ref(false)
const restoredDraftBaseVersion = ref<number | null>(null)
const restoredDraftSavedAt = ref('')
/** 最后一次服务端（或保存成功）的标题/正文快照，用来判断编辑器是否有未提交修改 */
const serverTitle = ref('')
const serverContent = ref('')

const newBaseName = ref('')
const newFolderName = ref('')
const newDocTitle = ref('')

const searchQuery = ref('')
const searchedQuery = ref('')
const searching = ref(false)
const searchResults = ref<CitationSnippet[]>([])
const searchStatus = ref('')
const activeCitation = ref<CitationSnippet | null>(null)
const citationDocTitle = ref('')

const activeKb = computed(() => bases.value.find((item) => item.kbId === activeKbId.value) ?? null)

/**
 * 自动保存草稿：编辑防抖 800ms 写 localStorage；
 * 内容与最后一次服务端状态一致时自动清除草稿；组件卸载前兜底落盘。
 */
const draft = useDraftAutosave({
  resolveKey: () =>
    ownerId.value && activeDoc.value
      ? { ownerId: ownerId.value, docId: activeDoc.value.docId }
      : null,
  buildPayload: () =>
    activeDoc.value
      ? {
          title: editorTitle.value,
          content: editorContent.value,
          baseVersion: editorVersion.value
        }
      : null,
  isDirty: () =>
    Boolean(activeDoc.value) &&
    (editorTitle.value !== serverTitle.value || editorContent.value !== serverContent.value),
  onError: (message) => feedback.push('error', message)
})

const draftStatusText = computed(() => {
  if (draft.state.value === 'pending') return '草稿编辑中…'
  if (draft.state.value === 'saved') return `草稿已自动保存 ${formatClock(draft.savedAt.value)}`
  if (draft.state.value === 'error') return '草稿保存失败（本地存储不可用）'
  return ''
})

watch([editorTitle, editorContent], () => {
  if (activeDoc.value) {
    draft.schedule()
  }
})

function formatClock(iso: string): string {
  if (!iso) return ''
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return ''
  return date.toLocaleTimeString('zh-CN', { hour12: false })
}

const folderNodes = computed<FolderNode[]>(() => buildFolderTree(folders.value))

function buildFolderTree(list: KbFolder[]): FolderNode[] {
  const children = new Map<string, KbFolder[]>()
  list.forEach((folder) => {
    const key = folder.parentId || ''
    const bucket = children.get(key) ?? []
    bucket.push(folder)
    children.set(key, bucket)
  })
  const result: FolderNode[] = []
  const visited = new Set<string>()
  const walk = (parentKey: string, depth: number) => {
    const bucket = children.get(parentKey) ?? []
    bucket.forEach((folder) => {
      if (visited.has(folder.folderId)) return
      visited.add(folder.folderId)
      result.push({ ...folder, depth })
      walk(folder.folderId, depth + 1)
    })
  }
  walk('', 0)
  // 防御：父节点缺失的孤儿目录仍要可见
  list.forEach((folder) => {
    if (!visited.has(folder.folderId)) {
      result.push({ ...folder, depth: 0 })
    }
  })
  return result
}

async function loadBases() {
  try {
    const page = await http.get<CursorPage<KbBase>>('/api/v1/kb/bases?limit=100')
    bases.value = page.items ?? []
    if (!activeKbId.value && bases.value.length > 0) {
      await selectBase(bases.value[0].kbId)
    }
  } catch (err) {
    feedback.push('error', `加载知识库失败：${describeError(err)}`)
  }
}

async function selectBase(kbId: string) {
  // 切换知识库会清空当前编辑器，先把未落盘的草稿写进 localStorage，避免丢内容
  draft.flush()
  documentRequest++
  folders.value = []
  documents.value = []
  activeKbId.value = kbId
  activeFolderId.value = ''
  activeDoc.value = null
  conflictText.value = ''
  draftRestored.value = false
  restoredDraftBaseVersion.value = null
  restoredDraftSavedAt.value = ''
  await Promise.all([loadFolders(), loadDocuments()])
}

async function loadFolders() {
  const request = ++folderRequest
  if (!activeKbId.value) {
    folders.value = []
    return
  }
  try {
    const page = await http.get<CursorPage<KbFolder>>(
      `/api/v1/kb/bases/${encodeURIComponent(activeKbId.value)}/folders?limit=100`
    )
    if (request === folderRequest) folders.value = page.items ?? []
  } catch (err) {
    if (request === folderRequest) feedback.push('error', `加载目录失败：${describeError(err)}`)
  }
}

async function loadDocuments() {
  const request = ++documentListRequest
  if (!activeKbId.value) {
    documents.value = []
    return
  }
  loading.value = true
  try {
    const params = new URLSearchParams({ kbId: activeKbId.value, limit: '100' })
    if (activeFolderId.value) {
      params.set('folderId', activeFolderId.value)
    }
    const page = await http.get<CursorPage<KbDocument>>(`/api/v1/kb/documents?${params.toString()}`)
    if (request === documentListRequest) documents.value = page.items ?? []
  } catch (err) {
    if (request === documentListRequest) feedback.push('error', `加载文档失败：${describeError(err)}`)
  } finally {
    if (request === documentListRequest) loading.value = false
  }
}

async function createBase() {
  const name = newBaseName.value.trim()
  if (!name) {
    feedback.push('info', '请输入知识库名称')
    return
  }
  try {
    const created = await http.post<KbBase>('/api/v1/kb/bases', { name })
    newBaseName.value = ''
    await loadBases()
    if (created.kbId) {
      await selectBase(created.kbId)
    }
    feedback.push('ok', `知识库「${created.name}」已创建`)
  } catch (err) {
    feedback.push('error', `创建知识库失败：${describeError(err)}`)
  }
}

async function createFolder() {
  const name = newFolderName.value.trim()
  if (!activeKbId.value) {
    feedback.push('info', '请先选择知识库')
    return
  }
  if (!name) {
    feedback.push('info', '请输入目录名称')
    return
  }
  try {
    await http.post<KbFolder>(`/api/v1/kb/bases/${encodeURIComponent(activeKbId.value)}/folders`, {
      name,
      parentId: activeFolderId.value || null
    })
    newFolderName.value = ''
    await loadFolders()
    feedback.push('ok', '目录已创建')
  } catch (err) {
    feedback.push('error', `创建目录失败：${describeError(err)}`)
  }
}

async function createDocument() {
  if (!activeKbId.value) {
    feedback.push('info', '请先选择知识库')
    return
  }
  const title = newDocTitle.value.trim() || '未命名笔记'
  try {
    const created = await http.post<KbDocument>('/api/v1/kb/documents', {
      kbId: activeKbId.value,
      folderId: activeFolderId.value || undefined,
      title,
      contentMarkdown: `# ${title}\n\n`
    })
    newDocTitle.value = ''
    await loadDocuments()
    await openDocument(created.docId)
    feedback.push('ok', '笔记已创建')
  } catch (err) {
    feedback.push('error', `创建笔记失败：${describeError(err)}`)
  }
}

async function onImportChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (!/\.(md|markdown|txt)$/i.test(file.name)) {
    feedback.push('info', '仅支持导入 .md / .markdown / .txt 文件')
    return
  }
  if (!activeKbId.value) {
    feedback.push('info', '请先选择知识库')
    return
  }
  importing.value = true
  try {
    const text = await file.text()
    const created = await http.post<KbDocument>('/api/v1/kb/documents', {
      kbId: activeKbId.value,
      folderId: activeFolderId.value || undefined,
      title: fileBaseName(file.name),
      contentMarkdown: text
    })
    await loadDocuments()
    await openDocument(created.docId)
    feedback.push('ok', `已导入 ${file.name}（由前端读取内容后创建笔记）`)
  } catch (err) {
    feedback.push('error', `导入失败：${describeError(err)}`)
  } finally {
    importing.value = false
  }
}

/** 把服务端文档应用到编辑器，并记录「最后一次服务端状态」快照 */
function applyServerContent(doc: KbDocument) {
  editorTitle.value = doc.title
  editorContent.value = doc.contentMarkdown ?? ''
  editorVersion.value = doc.version
  serverTitle.value = doc.title
  serverContent.value = doc.contentMarkdown ?? ''
  editorMode.value = 'edit'
  conflictText.value = ''
  draftRestored.value = false
  restoredDraftBaseVersion.value = null
  restoredDraftSavedAt.value = ''
}

/** 打开文档后尝试恢复该用户 + 该文档的草稿；恢复与否都不影响服务端内容正确加载 */
function restoreDraftFor(doc: KbDocument) {
  if (!ownerId.value) return
  const result = readKbDraft(ownerId.value, doc.docId)
  if (result.status === 'corrupt' || result.status === 'identity-mismatch') {
    // 损坏或身份不符的草稿直接清理，避免脏数据一直存在
    clearKbDraft(ownerId.value, doc.docId)
    return
  }
  const draftRecord = result.draft
  if (!draftRecord) return

  const serverText = doc.contentMarkdown ?? ''
  if (draftRecord.content === serverText && draftRecord.title === doc.title) {
    // 草稿与服务端完全一致，说明上次其实已经保存过，直接清掉
    clearKbDraft(ownerId.value, doc.docId)
    return
  }

  editorTitle.value = draftRecord.title
  editorContent.value = draftRecord.content
  draftRestored.value = true
  restoredDraftBaseVersion.value = draftRecord.baseVersion
  restoredDraftSavedAt.value = draftRecord.savedAt
  if (draftRecord.baseVersion !== doc.version) {
    conflictText.value = `未提交草稿基于 v${draftRecord.baseVersion}，服务端已更新到 v${doc.version}。草稿已保留；直接保存会被乐观锁拒绝（409），请先复制内容再重新加载，或选择放弃草稿使用最新版本。`
  }
  feedback.push('info', '已恢复上次未提交的草稿')
}

async function openDocument(docId: string) {
  const request = ++documentRequest
  // 切换文档前先把上一篇的编辑内容落盘，防止防抖窗口内切走丢失
  draft.flush()
  try {
    const doc = await http.get<KbDocument>(`/api/v1/kb/documents/${encodeURIComponent(docId)}`)
    if (request !== documentRequest) return
    draft.flush()
    activeDoc.value = doc
    applyServerContent(doc)
    restoreDraftFor(doc)
    // 修复（P0 定点开发 AC-CORE-004）：记住最后打开的文档，
    // 让刷新 / 从其它页面返回时能自动重开该文档并恢复草稿，
    // 而不是停在「未选中文档」的空状态、要求用户再点一次。
    rememberLastDocument(ownerId.value, doc.docId)
  } catch (err) {
    if (request === documentRequest) feedback.push('error', `打开文档失败：${describeError(err)}`)
  }
}

async function saveDocument() {
  const doc = activeDoc.value
  if (!doc || saving.value) return
  const submittedTitle = editorTitle.value
  const submittedContent = editorContent.value
  saving.value = true
  conflictText.value = ''
  try {
    const updated = await http.put<KbDocument>(
      `/api/v1/kb/documents/${encodeURIComponent(doc.docId)}`,
      {
        expectedVersion: editorVersion.value,
        title: submittedTitle.trim() || doc.title,
        contentMarkdown: submittedContent
      }
    )
    if (activeDoc.value?.docId !== doc.docId) {
      feedback.push('ok', `已保存「${updated.title}」`)
      return
    }
    const editedWhileSaving = editorTitle.value !== submittedTitle || editorContent.value !== submittedContent
    activeDoc.value = updated
    editorVersion.value = updated.version
    serverTitle.value = updated.title
    serverContent.value = updated.contentMarkdown ?? submittedContent
    if (editedWhileSaving) {
      draft.flush()
    } else {
      editorTitle.value = serverTitle.value
      editorContent.value = serverContent.value
      draft.clear()
      draftRestored.value = false
      restoredDraftBaseVersion.value = null
      restoredDraftSavedAt.value = ''
    }
    await loadDocuments()
    feedback.push('ok', `已保存，当前版本 v${updated.version}`)
  } catch (err) {
    if (err instanceof ApiError && (err.code === 'VERSION_CONFLICT' || err.status === 409)) {
      if (activeDoc.value?.docId !== doc.docId) {
        feedback.push('error', `「${doc.title}」存在版本冲突，草稿仍保留`)
        return
      }
      draft.flush()
      conflictText.value = `保存冲突：文档已被其他操作修改（本地版本 v${editorVersion.value}）。你的内容已自动存为本地草稿，不会丢失；可先复制内容，再「放弃草稿并加载最新版」后重新粘贴，避免覆盖他人修改。`
    } else {
      feedback.push('error', `保存失败：${describeError(err)}`)
    }
  } finally {
    saving.value = false
  }
}

/** 冲突后「保留草稿」重载：刷新服务端快照，本地草稿保持可恢复状态 */
async function reloadAfterConflict() {
  const doc = activeDoc.value
  if (!doc) return
  draft.flush()
  try {
    const latest = await http.get<KbDocument>(`/api/v1/kb/documents/${encodeURIComponent(doc.docId)}`)
    activeDoc.value = latest
    applyServerContent(latest)
    restoreDraftFor(latest)
  } catch (err) {
    feedback.push('error', `重新加载失败：${describeError(err)}`)
  }
}

/** 冲突后「放弃草稿」：清除本地草稿并以服务端最新版本覆盖编辑器 */
async function discardDraftAndReload() {
  const doc = activeDoc.value
  if (!doc) return
  draft.clear()
  try {
    const latest = await http.get<KbDocument>(`/api/v1/kb/documents/${encodeURIComponent(doc.docId)}`)
    activeDoc.value = latest
    applyServerContent(latest)
    feedback.push('ok', '已放弃草稿，加载服务端最新版本')
  } catch (err) {
    feedback.push('error', `重新加载失败：${describeError(err)}`)
  }
}

/** 导出当前文档为本地 .md 文件（复用后端 export 接口，只导出本人文档）。 */
async function exportDocument() {
  const doc = activeDoc.value
  if (!doc) return
  try {
    const exported = await http.get<{ title: string; markdown: string; revisionId?: string }>(
      `/api/v1/kb/documents/${encodeURIComponent(doc.docId)}/export`
    )
    const blob = new Blob([exported.markdown ?? ''], { type: 'text/markdown;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = `${exported.title || doc.title}.md`
    document.body.appendChild(anchor)
    anchor.click()
    anchor.remove()
    URL.revokeObjectURL(url)
    feedback.push('ok', `已导出「${exported.title || doc.title}」`)
  } catch (err) {
    feedback.push('error', `导出失败：${describeError(err)}`)
  }
}

const docMenuItems = [
  { key: 'export', label: '导出 Markdown' },
  { key: 'delete', label: '删除文档', danger: true }
]

function onDocMenuSelect(key: string) {
  if (!activeDoc.value) return
  if (key === 'export') {
    void exportDocument()
  } else if (key === 'delete') {
    void deleteDocument(activeDoc.value)
  }
}

async function deleteDocument(doc: KbDocument) {
  if (!await requestGlassConfirmation('删除文档', `确认删除「${doc.title}」？删除后该文档会立刻从全文检索与引用中消失。`, '删除')) return
  deletingDocId.value = doc.docId
  try {
    await http.delete<void>(`/api/v1/kb/documents/${encodeURIComponent(doc.docId)}`)
    // 删除后清掉「最后打开文档」记忆，避免下次刷新自动重开一篇已删文档
    forgetLastDocument(ownerId.value, doc.docId)
    if (activeDoc.value?.docId === doc.docId) {
      // 文档已删除：草稿失去意义，一并清掉
      draft.clear()
      clearKbDraft(ownerId.value, doc.docId)
      activeDoc.value = null
      editorTitle.value = ''
      editorContent.value = ''
      editorVersion.value = 0
      serverTitle.value = ''
      serverContent.value = ''
      draftRestored.value = false
      restoredDraftBaseVersion.value = null
      restoredDraftSavedAt.value = ''
    }
    await loadDocuments()
    feedback.push('ok', '文档已删除：删文即刻不可搜（检索与引用立即失效）')
  } catch (err) {
    feedback.push('error', `删除失败：${describeError(err)}`)
  } finally {
    deletingDocId.value = ''
  }
}

async function runSearch() {
  if (searching.value) return
  const query = searchQuery.value.trim()
  if (!query) {
    feedback.push('info', '请输入检索关键词')
    return
  }
  searching.value = true
  try {
    const kbIds = activeKbId.value
      ? [activeKbId.value]
      : bases.value.map((item) => item.kbId)
    const result = await http.post<KbSearchResponse>('/api/v1/kb/search', {
      kbIds,
      query,
      limit: 10
    })
    searchStatus.value = result.indexStatus
    searchResults.value = result.items ?? []
    searchedQuery.value = query
    if (searchResults.value.length === 0) {
      feedback.push('info', '没有命中任何片段')
    }
  } catch (err) {
    feedback.push('error', `检索失败：${describeError(err)}`)
  } finally {
    searching.value = false
  }
}

async function openCitation(citation: CitationSnippet) {
  activeCitation.value = citation
  try {
    const doc = await http.get<KbDocument>(`/api/v1/kb/documents/${encodeURIComponent(citation.docId)}`)
    citationDocTitle.value = doc.title
    if (doc.kbId && doc.kbId !== activeKbId.value) {
      await selectBase(doc.kbId)
    }
    await openDocument(doc.docId)
    editorMode.value = 'preview'
  } catch (err) {
    feedback.push('error', `定位引用失败：${describeError(err)}`)
  }
}

function resetCitation() {
  activeCitation.value = null
  citationDocTitle.value = ''
}

function selectFolder(folderId: string) {
  activeFolderId.value = folderId
  void loadDocuments()
}

/** 支持从任务产物 / 检索结果直接以 ?docId= 打开某篇笔记 */
async function openDocumentFromQuery(docId: string) {
  try {
    const doc = await http.get<KbDocument>(`/api/v1/kb/documents/${encodeURIComponent(docId)}`)
    if (doc.kbId && doc.kbId !== activeKbId.value) {
      await selectBase(doc.kbId)
    }
    await loadDocuments()
    await openDocument(doc.docId)
    editorMode.value = 'preview'
    feedback.push('info', `已打开笔记：${doc.title}`)
  } catch (err) {
    feedback.push('error', `打开指定文档失败：${describeError(err)}`)
  }
}

/** 草稿 key 依赖 ownerId：以 /auth/me 为准，失败时退回登录缓存，仍为空则不落草稿（宁可不存，也绝不串用户） */
async function ensureOwnerId() {
  try {
    const me = await http.get<UserProfile>('/api/v1/auth/me')
    if (me?.userId) {
      ownerId.value = me.userId
      authStore.updateProfile(me)
    }
  } catch {
    ownerId.value = authStore.user?.userId ?? ''
  }
}

onMounted(async () => {
  await ensureOwnerId()
  await loadBases()
  const queryDocId = route.query.docId
  if (typeof queryDocId === 'string' && queryDocId.trim()) {
    await openDocumentFromQuery(queryDocId.trim())
    return
  }
  // 修复（P0 定点开发 AC-CORE-004）：无 ?docId 时（刷新 / 从其它页面返回），
  // 回退到「本用户上次打开的文档」自动重开，用户无需再点一次。
  // 找不到或该文档已被删除时静默忽略，不打扰用户。
  const lastDocId = recallLastDocument(ownerId.value)
  if (lastDocId) {
    await openDocumentFromQuery(lastDocId)
  }
})
</script>

<template>
  <div class="xz-page kb-page">
    <PageHeader title="知识库与笔记" description="查找资料，整理文档和笔记。">
      <div class="xz-row">
        <GlassUpload :label="importing ? '处理中…' : '导入 MD / TXT'" :busy="importing" accept=".md,.markdown,.txt,text/markdown,text/plain" @change="onImportChange" />
        <GlassRefresh type="button" class="xz-btn" :busy="loading" @click="loadDocuments">刷新文档</GlassRefresh>
      </div>
    </PageHeader>

    <GlassPanel class="kb-search">
      <div class="xz-panel-title">
        <span>全文检索与引用溯源</span>
        <small v-if="searchStatus">索引状态 {{ searchStatus }}</small>
      </div>
      <GlassSearch v-model="searchQuery" label="搜索文档正文" :busy="searching" @search="runSearch" />
      <div v-if="searchResults.length === 0 && (searching || searchedQuery)" class="xz-empty" role="status">
        {{ searching ? '正在查找资料…' : `没有找到「${searchedQuery}」` }}
      </div>
      <ul v-else-if="searchResults.length" class="search-results">
        <li v-for="(item, index) in searchResults" :key="`${item.docId}-${item.charStart}-${index}`">
          <GlassButton type="button" class="search-hit" @click="openCitation(item)">
            <span class="hit-index">[{{ index + 1 }}]</span>
            <span class="hit-body">
              <span class="hit-excerpt">{{ item.excerpt }}</span>
              <span class="hit-meta xz-mono">
                {{ item.docId }} · rev {{ item.revisionId }} · {{ item.charStart }}-{{ item.charEnd }}
                <template v-if="item.headingPath"> · {{ item.headingPath }}</template>
              </span>
            </span>
          </GlassButton>
        </li>
      </ul>
    </GlassPanel>

    <div class="kb-split">
      <div class="kb-left">
        <GlassPanel>
          <div class="xz-panel-title">
            <span>知识库</span>
          </div>
          <div v-if="bases.length === 0" class="xz-empty">暂无知识库，请先创建</div>
          <ul v-else class="base-list">
            <li
              v-for="base in bases"
              :key="base.kbId"
              :class="{ active: base.kbId === activeKbId }"
              @click="selectBase(base.kbId)"
            >
              <div class="base-name">{{ base.name }}</div>
              <div v-if="base.description" class="base-desc">{{ base.description }}</div>
            </li>
          </ul>
          <div class="inline-form">
            <input v-model="newBaseName" class="xz-input" type="text" placeholder="新知识库名称" />
            <GlassButton type="button" class="xz-btn small" @click="createBase">新建</GlassButton>
          </div>
        </GlassPanel>

        <GlassPanel>
          <div class="xz-panel-title">
            <span>目录树</span>
          </div>
          <div v-if="folderNodes.length === 0" class="xz-empty">暂无目录</div>
          <ul v-else class="folder-list">
            <li class="folder-item" :class="{ active: activeFolderId === '' }" @click="selectFolder('')">
              <span class="folder-name">全部文档</span>
            </li>
            <li
              v-for="folder in folderNodes"
              :key="folder.folderId"
              class="folder-item"
              :class="{ active: activeFolderId === folder.folderId }"
              :style="{ paddingLeft: `${10 + folder.depth * 14}px` }"
              @click="selectFolder(folder.folderId)"
            >
              <span class="folder-name">{{ folder.name }}</span>
            </li>
          </ul>
          <div class="inline-form">
            <input v-model="newFolderName" class="xz-input" type="text" placeholder="新目录名称" />
            <GlassButton type="button" class="xz-btn small" :disabled="!activeKbId" @click="createFolder">
              新建
            </GlassButton>
          </div>
        </GlassPanel>

        <GlassPanel>
          <div class="xz-panel-title">
            <span>文档</span>
            <small>{{ documents.length }} 篇</small>
          </div>
          <div v-if="documents.length === 0" class="xz-empty">
            {{ loading ? '加载中…' : '暂无文档' }}
          </div>
          <ul v-else class="doc-list">
            <li
              v-for="doc in documents"
              :key="doc.docId"
              class="doc-item"
              :class="{ active: activeDoc?.docId === doc.docId }"
              @click="openDocument(doc.docId)"
            >
              <div class="doc-title">{{ doc.title }}</div>
              <div class="doc-meta">
                <StatusPill :status="doc.status" />
                <span class="xz-mono">v{{ doc.version }}</span>
              </div>
            </li>
          </ul>
          <div class="inline-form">
            <input
              v-model="newDocTitle"
              class="xz-input"
              type="text"
              placeholder="新笔记标题"
              @keyup.enter="createDocument"
            />
            <GlassButton type="button" class="xz-btn small" :disabled="!activeKbId" @click="createDocument">
              新建
            </GlassButton>
          </div>
        </GlassPanel>
      </div>

      <div class="kb-right">
        <GlassPanel>
          <div class="xz-panel-title">
            <span>
              编辑器
              <template v-if="activeDoc">
                <span class="xz-mono"> · {{ activeDoc.docId }}</span>
              </template>
            </span>
            <small v-if="activeKb">知识库：{{ activeKb.name }}</small>
          </div>

          <div v-if="!activeDoc" class="xz-empty document-empty">
            从左侧选择文档，或先在「全部文档」下新建 / 导入一篇 Markdown 笔记。
          </div>

          <template v-else>
            <div v-if="draftRestored" class="draft-box" data-testid="draft-restored-banner">
              <div class="draft-box-text">
                📝 已恢复上次未提交的草稿
                <template v-if="restoredDraftBaseVersion !== null">
                  （基于 v{{ restoredDraftBaseVersion }}<template v-if="restoredDraftSavedAt">
                    ，自动保存于 {{ formatClock(restoredDraftSavedAt) }}</template>）
                </template>
              </div>
              <GlassButton type="button" class="xz-btn small" data-testid="draft-discard" @click="discardDraftAndReload">
                放弃草稿，加载服务端最新版本
              </GlassButton>
            </div>

            <div class="editor-title-row">
              <input
                v-model="editorTitle"
                class="xz-input title-input"
                type="text"
                placeholder="标题"
                data-testid="kb-editor-title"
              />
              <GlassTooltip :content="`当前服务端修订版本 v${editorVersion}`">
                <span class="version-pill xz-pill info" tabindex="0">v{{ editorVersion }}</span>
              </GlassTooltip>
            </div>

            <div class="editor-tabs">
              <PrecisionSegmented
                v-model="editorMode"
                label="文档视图"
                :options="[
                  { value: 'edit', label: '编辑' },
                  { value: 'preview', label: '预览' },
                  { value: 'graph', label: '知识图谱' }
                ]"
              />
            </div>

            <div v-show="editorMode === 'edit'" class="editor-wrap">
              <MarkdownEditor
                v-model="editorContent"
                :disabled="saving"
                placeholder="开始写作，输入 / 唤起命令…"
                @save="saveDocument"
              />
            </div>
            <div v-if="editorMode === 'preview'" class="preview-box">
              <MarkdownPreview :markdown="editorContent" />
            </div>
            <div v-if="editorMode === 'graph'" class="graph-box">
              <KnowledgeGraph :kb-id="activeKbId" @open-document="openDocument" />
            </div>

            <div v-if="conflictText" class="conflict-box" data-testid="kb-conflict">
              <div>⚠ {{ conflictText }}</div>
              <div class="conflict-actions">
                <GlassButton type="button" class="xz-btn small" data-testid="kb-conflict-keep" @click="reloadAfterConflict">
                  保留草稿并重载
                </GlassButton>
                <GlassButton type="button" class="xz-btn small" data-testid="kb-conflict-discard" @click="discardDraftAndReload">
                  放弃草稿用最新版
                </GlassButton>
              </div>
            </div>

            <div class="editor-actions">
              <GlassButton type="button" class="xz-btn primary" :disabled="saving" data-testid="kb-save" @click="saveDocument">
                {{ saving ? '保存中…' : '保存为新修订' }}
              </GlassButton>
              <GlassMenu :items="docMenuItems" :disabled="deletingDocId === activeDoc.docId" @select="onDocMenuSelect">
                <template #trigger>
                  <GlassButton type="button" class="xz-btn">
                    {{ deletingDocId === activeDoc.docId ? '处理中…' : '更多操作' }}
                  </GlassButton>
                </template>
              </GlassMenu>
              <span class="draft-status" data-testid="draft-status">{{ draftStatusText }}</span>
            </div>
          </template>
        </GlassPanel>

        <GlassPanel v-if="activeCitation" class="citation-panel">
          <div class="xz-panel-title">
            <span>引用出处</span>
            <GlassButton type="button" class="xz-btn ghost small" @click="resetCitation">收起</GlassButton>
          </div>
          <div class="citation-head">
            <span class="citation-doc">{{ citationDocTitle || activeCitation.docId }}</span>
            <span class="xz-mono">rev {{ activeCitation.revisionId }}</span>
          </div>
          <blockquote class="citation-excerpt">
            <mark>{{ activeCitation.excerpt }}</mark>
          </blockquote>
          <div class="citation-meta xz-mono">
            字符区间 {{ activeCitation.charStart }}-{{ activeCitation.charEnd }}
            <template v-if="activeCitation.headingPath"> · 标题路径 {{ activeCitation.headingPath }}</template>
          </div>
        </GlassPanel>
      </div>
    </div>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.document-empty {
  min-height: 330px;
  display: grid;
  align-content: center;
  justify-items: center;
  gap: 12px;
}
.document-empty::before {
  content: '▤';
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  border-radius: 15px;
  border: 1px solid var(--xz-ui-line);
  background: var(--xz-ui-glass-bright);
  color: var(--xz-ui-accent);
  font-size: 26px;
}

.kb-page {
  max-width: 1320px;
  margin-inline: auto;
  gap: 18px;
}

.kb-search .xz-panel-title {
  font-size: 16px;
  color: var(--xz-ui-ink);
}

.kb-page .xz-btn.primary {
  background: var(--xz-ui-accent);
  border-color: var(--xz-ui-accent);
  color: white;
}





.search-results {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 260px;
  overflow-y: auto;
}

.search-hit {
  width: 100%;
  display: flex;
  gap: 10px;
  text-align: left;
  padding: 9px 10px;
  border: 1px solid #b1c5f03b;
  border-radius: 7px;
  background: #23324c;
  cursor: pointer;
  font-family: inherit;
}

.search-hit:hover {
  border-color: #a1b6f58e;
  background: #273a58;
}

.hit-index {
  color: #c3b8ff;
  font-size: 12px;
  font-weight: 700;
  flex: none;
}

.hit-body {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.hit-excerpt {
  font-size: 12px;
  color: #f0f3ff;
  line-height: 1.6;
  word-break: break-word;
}

.hit-meta {
  color: #afbdd9;
}

.kb-split {
  display: grid;
  grid-template-columns: minmax(230px, 3fr) minmax(0, 7fr);
  gap: 16px;
  align-items: start;
}

.kb-left {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.kb-right {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.base-list,
.folder-list,
.doc-list {
  list-style: none;
  margin: 0 0 10px;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: 220px;
  overflow-y: auto;
}

.base-list li,
.doc-item {
  padding: 8px 10px;
  border: 1px solid #b1c5f03b;
  border-radius: 7px;
  cursor: pointer;
  background: #23324c;
}

.base-list li:hover,
.doc-item:hover,
.folder-item:hover {
  background: #273a58;
  border-color: #b1c5f052;
}

.base-list li.active,
.doc-item.active,
.folder-item.active {
  border-color: #2563eb;
  background: #354369;
}

.base-name,
.doc-title,
.folder-name {
  font-size: 13px;
  font-weight: 600;
  color: #f0f3ff;
  word-break: break-word;
}

.base-desc {
  margin-top: 2px;
  font-size: 11px;
  color: #b8c5e3;
}

.folder-item {
  padding: 6px 10px;
  border-radius: 6px;
  cursor: pointer;
  background: #23324c;
}

.doc-meta {
  margin-top: 4px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.inline-form {
  display: flex;
  gap: 6px;
}

.inline-form .xz-input {
  flex: 1;
}

.editor-title-row {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

.title-input {
  font-size: 15px;
  font-weight: 600;
}

.version-pill {
  flex: none;
}

.editor-tabs {
  display: inline-flex;
  gap: 4px;
  padding: 3px;
  background: #233452;
  border-radius: 7px;
  margin-bottom: 10px;
}

.editor-textarea {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 13px;
}

.preview-box {
  min-height: 320px;
  max-height: 520px;
  overflow-y: auto;
  border: 1px solid #b1c5f03b;
  border-radius: 8px;
  padding: 12px 14px;
  background: #23324c;
}

.editor-wrap {
  min-height: 380px;
}

.graph-box {
  border: 1px solid var(--line, rgba(62, 91, 105, 0.16));
  border-radius: 10px;
  padding: 12px;
  background: var(--soft, rgba(255, 255, 255, 0.4));
}

.conflict-box {
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px solid #fecaca;
  background: #492e44;
  color: #ffd0dd;
  border-radius: 7px;
  font-size: 12px;
  line-height: 1.7;
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.editor-actions {
  margin-top: 12px;
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}


.citation-panel {
  border-color: #adc4ff68;
}

.citation-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 8px;
}

.citation-doc {
  font-size: 13px;
  font-weight: 600;
  color: #f0f3ff;
}

.citation-excerpt {
  margin: 0 0 8px;
  padding: 10px 12px;
  border-left: 4px solid #2563eb;
  background: #43364a;
  border-radius: 0 6px 6px 0;
  font-size: 13px;
  line-height: 1.7;
  color: #f0f3ff;
}

.citation-excerpt mark {
  background: #fde68a;
  padding: 0 2px;
}

.citation-meta {
  color: #b8c5e3;
}

.draft-box {
  margin-bottom: 10px;
  padding: 10px 12px;
  border: 1px solid #adc4ff68;
  background: #354369;
  color: #c7d6ff;
  border-radius: 7px;
  font-size: 12px;
  line-height: 1.7;
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.draft-box-text {
  flex: 1;
  min-width: 180px;
}

.conflict-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.draft-status {
  font-size: 11px;
  color: #c3b8ff;
}

/* 窄屏（<768px）响应式：单列布局，列表降低高度，操作区整行铺开 */
@media (max-width: 767px) {
  .kb-split {
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
  }

  .search-row {
    flex-direction: column;
    align-items: stretch;
  }

  .editor-actions {
    flex-direction: column;
    align-items: stretch;
  }

  .editor-actions .xz-btn {
    width: 100%;
  }

  .conflict-box,
  .draft-box {
    flex-direction: column;
    align-items: flex-start;
  }

  .base-list,
  .folder-list,
  .doc-list {
    max-height: 180px;
  }

  .preview-box {
    min-height: 220px;
    max-height: 360px;
  }

  .editor-title-row {
    flex-wrap: wrap;
  }
}
</style>
