<script setup lang="ts">
import { requestGlassConfirmation } from '@/components/xiaozhai-ui/glassConfirmation'
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassSelect from '@/components/xiaozhai-ui/GlassSelect.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import { onMounted, reactive, ref } from 'vue'
import { ApiError, http } from '@/api/http'
import type { CursorPage, MemoryEntry } from '@/api/types'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import StatusPill from '@/components/biz/StatusPill.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import { formatDateTime } from '@/components/biz/format'
import '@/components/biz/biz.css'

type MemoryCategory = MemoryEntry['category']
type StatementType = 'USER_EXPLICIT' | 'MODEL_INFERRED' | 'UNCONFIRMED_GUESS'
type MemoryAction = 'CORRECT' | 'CONFIRM' | 'REJECT' | 'SUPERSEDE' | 'REVOKE_EXTERNAL_SEND'

const feedback = useFeedback()

const memories = ref<MemoryEntry[]>([])
const loading = ref(false)
const statusFilter = ref('')
const categoryFilter = ref('')
const busyId = ref('')

const form = reactive({
  category: 'PREFERENCE' as MemoryCategory,
  topicKey: '',
  contentText: '',
  confirmed: true,
  allowExternalSend: false,
  statementType: 'USER_EXPLICIT' as StatementType,
  scope: 'GLOBAL'
})
const creating = ref(false)

const editingId = ref('')
const editingText = ref('')

async function loadMemories() {
  loading.value = true
  try {
    const params = new URLSearchParams({ limit: '100' })
    if (statusFilter.value) {
      params.set('status', statusFilter.value)
    }
    if (categoryFilter.value) {
      params.set('category', categoryFilter.value)
    }
    const page = await http.get<CursorPage<MemoryEntry>>(`/api/v1/memories?${params.toString()}`)
    memories.value = page.items ?? []
  } catch (err) {
    feedback.push('error', `加载记忆失败：${describeError(err)}`)
  } finally {
    loading.value = false
  }
}

async function createMemory() {
  if (!form.topicKey.trim()) {
    feedback.push('info', '请填写主题键（topicKey）')
    return
  }
  if (!form.contentText.trim()) {
    feedback.push('info', '请填写记忆内容')
    return
  }
  creating.value = true
  try {
    const created = await http.post<MemoryEntry>('/api/v1/memories', {
      category: form.category,
      topicKey: form.topicKey.trim(),
      contentText: form.contentText.trim(),
      confirmed: form.confirmed,
      allowExternalSend: form.allowExternalSend,
      statementType: form.statementType,
      scope: form.scope || 'GLOBAL'
    })
    memories.value = [created, ...memories.value]
    form.topicKey = ''
    form.contentText = ''
    const hint =
      created.status === 'CONFLICT_PENDING'
        ? '检测到同 topicKey 已有确认记忆，本条进入 CONFLICT_PENDING 等待裁决'
        : `记忆已创建（${created.status}）`
    feedback.push('ok', hint)
  } catch (err) {
    feedback.push('error', `创建记忆失败：${describeError(err)}`)
  } finally {
    creating.value = false
  }
}

async function patchMemory(
  memory: MemoryEntry,
  action: MemoryAction,
  contentText?: string,
  extra?: Record<string, unknown>
) {
  busyId.value = memory.memoryId
  try {
    const body: Record<string, unknown> = { expectedVersion: memory.version, action }
    if (contentText !== undefined) {
      body.contentText = contentText
    }
    if (extra) {
      Object.assign(body, extra)
    }
    const updated = await http.patch<MemoryEntry>(
      `/api/v1/memories/${encodeURIComponent(memory.memoryId)}`,
      body
    )
    replaceMemory(updated)
    feedback.push('ok', describeAction(action))
    return true
  } catch (err) {
    if (err instanceof ApiError && (err.code === 'VERSION_CONFLICT' || err.status === 409)) {
      feedback.push('error', '版本冲突：记忆已被其他操作修改，已为你刷新列表，请重试')
      await loadMemories()
    } else {
      feedback.push('error', `更新记忆失败：${describeError(err)}`)
    }
    return false
  } finally {
    busyId.value = ''
  }
}

function describeAction(action: MemoryAction): string {
  switch (action) {
    case 'CONFIRM':
      return '已确认该记忆'
    case 'REJECT':
      return '已拒绝该记忆'
    case 'CORRECT':
      return '记忆内容已更正'
    case 'SUPERSEDE':
      return '已标记为新旧替代关系'
    case 'REVOKE_EXTERNAL_SEND':
      return '已关闭该记忆的敏感外发'
    default:
      return '操作完成'
  }
}

function replaceMemory(updated: MemoryEntry) {
  const index = memories.value.findIndex((item) => item.memoryId === updated.memoryId)
  if (index >= 0) {
    memories.value[index] = updated
  } else {
    memories.value = [updated, ...memories.value]
  }
}

async function deleteMemory(memory: MemoryEntry) {
  if (!await requestGlassConfirmation('撤销记忆', '确认撤销该记忆？撤销后会立即阻断新请求中的记忆检索（保留审计记录）。', '撤销')) return
  busyId.value = memory.memoryId
  try {
    await http.delete<void>(
      `/api/v1/memories/${encodeURIComponent(memory.memoryId)}?expectedVersion=${memory.version}`
    )
    feedback.push('ok', '记忆已撤销（立即阻断新检索，并写入 mem_usage_log）')
    await loadMemories()
  } catch (err) {
    feedback.push('error', `撤销记忆失败：${describeError(err)}`)
  } finally {
    busyId.value = ''
  }
}

function startEdit(memory: MemoryEntry) {
  editingId.value = memory.memoryId
  editingText.value = memory.contentText
}

function cancelEdit() {
  editingId.value = ''
  editingText.value = ''
}

async function saveEdit(memory: MemoryEntry) {
  const text = editingText.value.trim()
  if (!text) {
    feedback.push('info', '记忆内容不能为空')
    return
  }
  const ok = await patchMemory(memory, 'CORRECT', text)
  if (ok) {
    cancelEdit()
  }
}

async function toggleExternalSend(memory: MemoryEntry) {
  if (memory.allowExternalSend) {
    await patchMemory(memory, 'REVOKE_EXTERNAL_SEND')
    return
  }
  // 后端 PATCH 支持局部更新 allowExternalSend；开启属于敏感动作，需用户显式点击
  const ok = await patchMemory(memory, 'CORRECT', memory.contentText, { allowExternalSend: true })
  if (ok) {
    feedback.push('info', '已开启该记忆的敏感外发（仅对已明确授权的外部模型生效）')
  }
}

onMounted(loadMemories)
</script>

<template>
  <div class="xz-page">
    <PageHeader title="长期记忆" description="查找、维护助手保存的记忆。">
      <div class="xz-row">
        <GlassSelect
          v-model="statusFilter"
          compact
          aria-label="记忆状态筛选"
          :options="[
            { value: '', label: '全部状态' },
            { value: 'CANDIDATE', label: 'CANDIDATE' },
            { value: 'CONFIRMED', label: 'CONFIRMED' },
            { value: 'CONFLICT_PENDING', label: 'CONFLICT_PENDING' },
            { value: 'REJECTED', label: 'REJECTED' },
            { value: 'REVOKED', label: 'REVOKED' },
            { value: 'SUPERSEDED', label: 'SUPERSEDED' },
            { value: 'EXPIRED', label: 'EXPIRED' }
          ]"
          @change="loadMemories"
        />
        <GlassSelect
          v-model="categoryFilter"
          compact
          aria-label="记忆分类筛选"
          :options="[
            { value: '', label: '全部分类' },
            { value: 'PREFERENCE', label: 'PREFERENCE' },
            { value: 'GOAL', label: 'GOAL' },
            { value: 'PROJECT', label: 'PROJECT' },
            { value: 'FACT', label: 'FACT' },
            { value: 'HEALTH', label: 'HEALTH' },
            { value: 'FINANCE', label: 'FINANCE' }
          ]"
          @change="loadMemories"
        />
        <GlassRefresh type="button" class="xz-btn" :busy="loading" @click="loadMemories">
          {{ loading ? '刷新中…' : '刷新' }}
        </GlassRefresh>
      </div>
    </PageHeader>

    <div class="xz-ui-desk xz-ui-desk--setup">
      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>新增记忆</span>
        </div>
        <div class="memory-form">
          <label class="xz-label">
            <span>分类</span>
            <GlassSelect
              v-model="form.category"
              aria-label="新增记忆分类"
              :options="[
                { value: 'PREFERENCE', label: 'PREFERENCE' },
                { value: 'GOAL', label: 'GOAL' },
                { value: 'PROJECT', label: 'PROJECT' },
                { value: 'FACT', label: 'FACT' },
                { value: 'HEALTH', label: 'HEALTH' },
                { value: 'FINANCE', label: 'FINANCE' }
              ]"
            />
          </label>
          <label class="xz-label">
            <span>主题键 topicKey</span>
            <input v-model="form.topicKey" class="xz-input" type="text" placeholder="如 favorite_editor" />
          </label>
          <label class="xz-label">
            <span>语句来源</span>
            <GlassSelect
              v-model="form.statementType"
              aria-label="语句来源"
              :options="[
                { value: 'USER_EXPLICIT', label: 'USER_EXPLICIT（用户明示）' },
                { value: 'MODEL_INFERRED', label: 'MODEL_INFERRED（模型推断）' },
                { value: 'UNCONFIRMED_GUESS', label: 'UNCONFIRMED_GUESS（未确认猜测）' }
              ]"
            />
          </label>
          <label class="xz-label">
            <span>作用域</span>
            <input v-model="form.scope" class="xz-input" type="text" placeholder="GLOBAL" />
          </label>
          <label class="xz-label memory-content-field">
            <span>记忆内容</span>
            <input v-model="form.contentText" class="xz-input" type="text" placeholder="例如：偏好使用 IntelliJ IDEA" />
          </label>
          <div class="xz-row memory-checks">
            <label class="xz-check">
              <input v-model="form.confirmed" type="checkbox" />
              直接确认（取消则作为候选）
            </label>
            <label class="xz-check">
              <input v-model="form.allowExternalSend" type="checkbox" />
              允许敏感外发
            </label>
            <GlassButton type="button" class="xz-btn primary" :disabled="creating" @click="createMemory">
              {{ creating ? '创建中…' : '创建记忆' }}
            </GlassButton>
          </div>
        </div>
      </GlassPanel>

      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>记忆列表</span>
        </div>

        <div v-if="memories.length === 0" class="xz-empty">
          {{ loading ? '加载中…' : '暂无记忆条目' }}
        </div>

        <div v-else class="memory-list">
          <article
            v-for="memory in memories"
            :key="memory.memoryId"
            class="memory-card"
            :class="{ conflict: memory.status === 'CONFLICT_PENDING', revoked: memory.status === 'REVOKED' }"
          >
            <div class="memory-head">
              <div class="memory-title">
                <span class="xz-pill info">{{ memory.category }}</span>
                <span class="memory-topic xz-mono">{{ memory.topicKey }}</span>
                <StatusPill :status="memory.status" />
                <span v-if="memory.allowExternalSend" class="xz-pill danger">允许外发</span>
                <span v-else class="xz-pill muted">外发关闭</span>
              </div>
              <span class="memory-version">v{{ memory.version }}</span>
            </div>

            <div v-if="editingId === memory.memoryId" class="memory-edit">
              <textarea v-model="editingText" class="xz-textarea" rows="3" />
              <div class="xz-row">
                <GlassButton type="button" class="xz-btn primary small" :disabled="busyId === memory.memoryId" @click="saveEdit(memory)">
                  保存更正
                </GlassButton>
                <GlassButton type="button" class="xz-btn small" @click="cancelEdit">取消</GlassButton>
              </div>
            </div>
            <p v-else class="memory-content">{{ memory.contentText }}</p>

            <div class="memory-meta">
              <span>来源 {{ memory.statementType || memory.sourceType || '未知' }}</span>
              <span v-if="memory.validFrom">生效 {{ formatDateTime(memory.validFrom) }}</span>
              <span v-if="memory.validTo">失效 {{ formatDateTime(memory.validTo) }}</span>
              <span class="xz-mono">{{ memory.memoryId }}</span>
            </div>

            <div v-if="memory.status === 'CONFLICT_PENDING'" class="conflict-tip">
              冲突裁决：确认本条会取代同 topicKey 的旧确认值；拒绝则保留旧值。
            </div>

            <div class="memory-actions">
              <GlassButton
                v-if="memory.status === 'CANDIDATE' || memory.status === 'CONFLICT_PENDING'"
                type="button"
                class="xz-btn small primary"
                :disabled="busyId === memory.memoryId"
                @click="patchMemory(memory, 'CONFIRM')"
              >
                确认
              </GlassButton>
              <GlassButton
                v-if="memory.status === 'CANDIDATE' || memory.status === 'CONFLICT_PENDING'"
                type="button"
                class="xz-btn small"
                :disabled="busyId === memory.memoryId"
                @click="patchMemory(memory, 'REJECT')"
              >
                拒绝
              </GlassButton>
              <GlassButton type="button" class="xz-btn small" @click="startEdit(memory)">更正内容</GlassButton>
              <GlassButton
                type="button"
                class="xz-btn small"
                :disabled="busyId === memory.memoryId"
                @click="toggleExternalSend(memory)"
              >
                {{ memory.allowExternalSend ? '关闭外发' : '开启外发' }}
              </GlassButton>
              <GlassButton
                type="button"
                class="xz-btn small danger"
                :disabled="busyId === memory.memoryId || memory.status === 'REVOKED'"
                @click="deleteMemory(memory)"
              >
                撤销记忆
              </GlassButton>
            </div>
          </article>
        </div>
      </GlassPanel>
    </div>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.filter-select {
  width: auto;
  min-width: 130px;
  padding: 4px 8px;
  font-size: 12px;
}

.memory-form {
  display: grid;
  grid-template-columns: 140px 180px 200px 120px minmax(0, 1fr);
  gap: 10px;
  align-items: end;
}

.memory-content-field {
  min-width: 200px;
}

.memory-checks {
  grid-column: 1 / -1;
}

@media (max-width: 1200px) {
  .memory-form {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.memory-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.memory-card {
  border: 1px solid #b1c5f03b;
  border-radius: 9px;
  padding: 12px;
  background: #23324c;
}

.memory-card.conflict {
  border-color: #fcd34d;
  background: #43364a;
}

.memory-card.revoked {
  opacity: 0.65;
  background: #192943;
}

.memory-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.memory-title {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.memory-topic {
  color: #cad5ee;
}

.memory-version {
  font-size: 11px;
  color: #afbdd9;
}

.memory-content {
  margin: 8px 0;
  font-size: 13px;
  line-height: 1.7;
  color: #f0f3ff;
  word-break: break-word;
}

.memory-edit {
  margin: 8px 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.memory-meta {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 11px;
  color: #afbdd9;
}

.conflict-tip {
  margin-top: 8px;
  padding: 7px 10px;
  border-radius: 6px;
  background: #fef3c7;
  color: #ffdbab;
  font-size: 11px;
  line-height: 1.6;
}

.memory-actions {
  margin-top: 10px;
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
</style>
