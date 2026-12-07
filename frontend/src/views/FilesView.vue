<script setup lang="ts">
import GlassSearch from '@/components/xiaozhai-ui/GlassSearch.vue'
import FolderPreview from '@/components/xiaozhai-ui/FolderPreview.vue'
import { requestGlassConfirmation } from '@/components/xiaozhai-ui/glassConfirmation'
import LoadingRows from '@/components/xiaozhai-ui/LoadingRows.vue'
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassProgress from '@/components/xiaozhai-ui/GlassProgress.vue'
import GlassUpload from '@/components/xiaozhai-ui/GlassUpload.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import { computed, onMounted, ref } from 'vue'
import { http } from '@/api/http'
import { readFileContent } from '@/api/fileContent'
import type { CursorPage, FileObject, UserProfile } from '@/api/types'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import StatusPill from '@/components/biz/StatusPill.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import { formatBytes } from '@/components/biz/format'
import { useWorkspace } from '@/components/biz/workspace'
import '@/components/biz/biz.css'

const feedback = useFeedback()
const { workspaceId, ensureWorkspace, setWorkspaceId } = useWorkspace()

/** Worker-Core 在 GET /files 顶层追加了 usedBytes/quotaBytes/workspaceId（additive） */
interface FileListResponse extends CursorPage<FileObject> {
  usedBytes?: number
  quotaBytes?: number
  workspaceId?: string
}

const files = ref<FileObject[]>([])
const searchDraft = ref('')
const searchTerm = ref('')
const selectedId = ref('')
const selectedFile = computed(() => files.value.find(file => file.fileId === selectedId.value))
const filteredFiles = computed(() => {
  const term = searchTerm.value.toLocaleLowerCase()
  return files.value.filter(file => !term || `${file.displayName} ${file.mimeType || ''}`.toLocaleLowerCase().includes(term))
})
const total = ref(0)
const quotaBytes = ref(0)
const serverUsedBytes = ref<number | null>(null)
const loading = ref(false)
const uploading = ref(false)
const deletingId = ref('')
const downloadingId = ref('')
const workspaceDraft = ref('')

const usedBytes = computed(() => {
  if (serverUsedBytes.value !== null) return serverUsedBytes.value
  return files.value.reduce((sum, item) => sum + (item.sizeBytes || 0), 0)
})

const quotaPercent = computed(() => {
  if (!quotaBytes.value) return 0
  return Math.min(100, Math.round((usedBytes.value / quotaBytes.value) * 1000) / 10)
})

const quotaTone = computed(() => {
  if (quotaPercent.value >= 90) return 'danger'
  if (quotaPercent.value >= 70) return 'warn'
  return ''
})

async function loadQuota() {
  try {
    const profile = await http.get<UserProfile>('/api/v1/auth/me')
    quotaBytes.value = profile.quotaBytes ?? 0
  } catch (err) {
    feedback.push('error', `读取配额失败：${describeError(err)}`)
  }
}

async function loadFiles() {
  loading.value = true
  try {
    const page = await http.get<FileListResponse>('/api/v1/files?limit=100')
    files.value = page.items ?? []
    total.value = page.total ?? files.value.length
    if (typeof page.usedBytes === 'number') {
      serverUsedBytes.value = page.usedBytes
    }
    if (typeof page.quotaBytes === 'number' && page.quotaBytes > 0) {
      quotaBytes.value = page.quotaBytes
    }
    if (page.workspaceId) {
      setWorkspaceId(page.workspaceId)
      workspaceDraft.value = page.workspaceId
    }
  } catch (err) {
    feedback.push('error', `加载文件列表失败：${describeError(err)}`)
  } finally {
    loading.value = false
  }
}

async function initPage() {
  await Promise.all([loadFiles(), loadQuota()])
  await ensureWorkspace()
  workspaceDraft.value = workspaceId.value
}

function saveWorkspaceId() {
  if (!workspaceDraft.value.trim()) {
    feedback.push('info', '请填写工作区 ID（形如 fws_xxx）')
    return
  }
  setWorkspaceId(workspaceDraft.value)
  feedback.push('ok', '工作区 ID 已保存到本地，可用于上传')
}

async function onFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  await uploadFile(file)
}

async function uploadFile(file: File) {
  uploading.value = true
  try {
    await ensureWorkspace()
    const form = new FormData()
    if (workspaceId.value) {
      form.append('workspaceId', workspaceId.value)
    }
    form.append('file', file)
    const created = await http.post<FileObject>('/api/v1/files/upload', form)
    files.value = [created, ...files.value]
    total.value += 1
    if (serverUsedBytes.value !== null) {
      serverUsedBytes.value += created.sizeBytes || 0
    }
    if (created.workspaceId) {
      setWorkspaceId(created.workspaceId)
      workspaceDraft.value = created.workspaceId
    }
    feedback.push('ok', `已上传 ${created.displayName}`)
  } catch (err) {
    feedback.push('error', `上传失败：${describeError(err)}`)
  } finally {
    uploading.value = false
  }
}

async function deleteFile(file: FileObject) {
  if (deletingId.value) return
  if (!await requestGlassConfirmation('删除文件', `确认删除「${file.displayName}」？删除后立即阻断读取。`, '删除')) return
  deletingId.value = file.fileId
  try {
    await http.delete<void>(`/api/v1/files/${encodeURIComponent(file.fileId)}`)
    files.value = files.value.filter((item) => item.fileId !== file.fileId)
    total.value = Math.max(0, total.value - 1)
    if (serverUsedBytes.value !== null) {
      serverUsedBytes.value = Math.max(0, serverUsedBytes.value - (file.sizeBytes || 0))
    }
    feedback.push('ok', '文件已逻辑删除')
  } catch (err) {
    feedback.push('error', `删除失败：${describeError(err)}`)
  } finally {
    deletingId.value = ''
  }
}

async function downloadFile(file: FileObject) {
  if (downloadingId.value) return
  downloadingId.value = file.fileId
  try {
    const response = await readFileContent(file.fileId)
    const blob = await response.blob()
    const objectUrl = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = objectUrl
    anchor.download = file.displayName
    anchor.click()
    URL.revokeObjectURL(objectUrl)
  } catch (err) {
    feedback.push('error', `下载失败：${describeError(err)}`)
  } finally {
    downloadingId.value = ''
  }
}

onMounted(initPage)
</script>

<template>
  <div class="xz-page">
    <PageHeader title="文件空间" description="上传和管理工作空间文件。">
      <div class="xz-row">
        <GlassRefresh type="button" class="xz-btn" :busy="loading" @click="initPage">
          {{ loading ? '刷新中…' : '刷新' }}
        </GlassRefresh>
        <GlassUpload :label="uploading ? '处理中…' : '上传文件'" :busy="uploading" @change="onFileChange" />
      </div>
    </PageHeader>

    <div class="file-desk">
      <div class="file-library">
        <GlassPanel class="xz-panel">
          <div class="xz-panel-title">
            <span>文件列表</span>
            <small>{{ filteredFiles.length }} 项</small>
          </div>
          <GlassSearch v-model="searchDraft" label="搜索当前文件" @search="searchTerm = searchDraft.trim()" />
          <GlassButton v-if="searchTerm" class="xz-btn small clear-file-filter" @click="searchDraft = ''; searchTerm = ''">清除筛选</GlassButton>
          <LoadingRows v-if="loading && files.length === 0" label="正在加载文件" />
          <div v-else-if="files.length === 0" class="xz-empty">暂无文件，点击右上角「上传文件」</div>
          <div v-else-if="!filteredFiles.length" class="xz-empty">没有匹配的文件</div>
          <table v-else class="xz-table">
            <thead>
              <tr>
                <th>文件名</th>
                <th>大小</th>
                <th>MIME</th>
                <th>状态</th>
                <th>SHA256</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="file in filteredFiles" :key="file.fileId" :class="{ active: selectedId === file.fileId }">
                <td>
                  <GlassButton class="file-name file-open" :aria-pressed="selectedId === file.fileId"
                    @click="selectedId = file.fileId">{{ file.displayName }}</GlassButton>
                  <div class="xz-mono">{{ file.fileId }}</div>
                </td>
                <td>{{ formatBytes(file.sizeBytes) }}</td>
                <td class="xz-mono">{{ file.mimeType || '未知' }}</td>
                <td><StatusPill :status="file.status" /></td>
                <td class="xz-mono">{{ (file.sha256 || '').slice(0, 16) }}…</td>
                <td>
                  <div class="xz-row">
                    <GlassButton
                      type="button"
                      class="xz-btn small"
                      :disabled="downloadingId === file.fileId"
                      @click="downloadFile(file)"
                    >
                      {{ downloadingId === file.fileId ? '下载中' : '下载' }}
                    </GlassButton>
                    <GlassButton
                      type="button"
                      class="xz-btn small danger"
                      :disabled="deletingId === file.fileId"
                      @click="deleteFile(file)"
                    >
                      {{ deletingId === file.fileId ? '删除中' : '删除' }}
                    </GlassButton>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </GlassPanel>
      </div>
      <aside class="file-inspector" aria-label="文件空间详情">
        <GlassPanel class="xz-panel">
          <div class="xz-panel-title">文件详情</div>
          <FolderPreview :file="selectedFile" :downloading="Boolean(downloadingId)" @download="downloadFile" @close="selectedId = ''" />
        </GlassPanel>
        <GlassPanel class="xz-panel">
          <div class="xz-panel-title">
            <span>存储配额</span>
            <small>{{ formatBytes(usedBytes) }} / {{ formatBytes(quotaBytes) }}（{{ quotaPercent }}%）</small>
          </div>
          <GlassProgress label="存储配额使用率" :value="quotaPercent" :tone="quotaTone" />
          <div class="quota-foot">
            <span>共 {{ total }} 个文件（当前页已加载 {{ files.length }} 个）</span>
            <span v-if="quotaBytes && usedBytes > quotaBytes" class="quota-warn">已超出配额</span>
          </div>
        </GlassPanel>

        <GlassPanel v-if="!workspaceId" class="xz-panel">
          <div class="xz-panel-title">
            <span>工作区 ID</span>
            <small>首次上传前需要确认目标工作区</small>
          </div>
          <div class="xz-msg info">
            后端没有「列出工作区」的接口。当账号下还没有任何文件时，前端无法自动探测 workspaceId，
            请填写你的工作区 ID（种子账号为 <span class="xz-mono">fws_alice_default</span> /
            <span class="xz-mono">fws_bob_default</span>）；若后端已支持缺省解析默认工作区，可直接留空上传。
          </div>
          <div class="xz-row workspace-row">
            <input
              v-model="workspaceDraft"
              class="xz-input"
              type="text"
              placeholder="fws_xxx"
              @keyup.enter="saveWorkspaceId"
            />
            <GlassButton type="button" class="xz-btn" @click="saveWorkspaceId">保存</GlassButton>
          </div>
        </GlassPanel>
      </aside>
    </div>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.file-open { color: var(--xz-ui-accent); background: transparent; border: 0; box-shadow: none; padding: 0; text-align: left; cursor: pointer; }
.clear-file-filter { margin-block: 7px; }
.file-library :deep(.glass-search) { margin-bottom: 9px; }
.file-desk {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(225px, 280px);
  align-items: start;
  gap: 18px;
}
.file-library,
.file-inspector { display: grid; gap: 14px; min-width: 0; }
.file-library > section { overflow-x: auto; }



.quota-foot {
  display: flex;
  justify-content: space-between;
  margin-top: 8px;
  font-size: 11px;
  color: #b8c5e3;
}

.quota-warn {
  color: #dc2626;
  font-weight: 600;
}

.workspace-row {
  margin-top: 10px;
  flex-wrap: nowrap;
}

.workspace-row .xz-input {
  max-width: 320px;
}

.file-name {
  font-size: 13px;
  font-weight: 600;
  color: #f0f3ff;
}
</style>
