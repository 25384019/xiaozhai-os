<script setup lang="ts">
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import { onMounted, ref } from 'vue'
import { http } from '@/api/http'
import type { AuditEventItem, CursorPage } from '@/api/types'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import StatusPill from '@/components/biz/StatusPill.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import { formatDateTime } from '@/components/biz/format'
import '@/components/biz/biz.css'

const feedback = useFeedback()

const events = ref<AuditEventItem[]>([])
const loading = ref(false)
const loadingMore = ref(false)
const taskRunId = ref('')
const traceId = ref('')
const nextCursor = ref('')
const hasMore = ref(false)
const total = ref<number | null>(null)

function buildParams(cursor: string): string {
  const params = new URLSearchParams({ limit: '50' })
  if (taskRunId.value.trim()) {
    params.set('taskRunId', taskRunId.value.trim())
  }
  if (traceId.value.trim()) {
    params.set('traceId', traceId.value.trim())
  }
  if (cursor) {
    params.set('cursor', cursor)
  }
  return params.toString()
}

async function loadEvents() {
  loading.value = true
  try {
    const page = await http.get<CursorPage<AuditEventItem>>(`/api/v1/sys/audit-events?${buildParams('')}`)
    events.value = page.items ?? []
    nextCursor.value = page.nextCursor ?? ''
    hasMore.value = Boolean(page.hasMore)
    total.value = page.total ?? null
  } catch (err) {
    feedback.push('error', `加载审计事件失败：${describeError(err)}`)
  } finally {
    loading.value = false
  }
}

async function loadMore() {
  if (!hasMore.value || !nextCursor.value) return
  loadingMore.value = true
  try {
    const page = await http.get<CursorPage<AuditEventItem>>(
      `/api/v1/sys/audit-events?${buildParams(nextCursor.value)}`
    )
    events.value = [...events.value, ...(page.items ?? [])]
    nextCursor.value = page.nextCursor ?? ''
    hasMore.value = Boolean(page.hasMore)
  } catch (err) {
    feedback.push('error', `加载更多失败：${describeError(err)}`)
  } finally {
    loadingMore.value = false
  }
}

function resetFilters() {
  taskRunId.value = ''
  traceId.value = ''
  void loadEvents()
}

onMounted(loadEvents)
</script>

<template>
  <div class="xz-page">
    <PageHeader title="审计记录" description="按条件查找工作空间中的操作记录。">
      <div class="xz-row">
        <span v-if="total !== null" class="xz-pill muted">共 {{ total }} 条</span>
        <GlassRefresh type="button" class="xz-btn" :busy="loading" @click="loadEvents">
          {{ loading ? '刷新中…' : '刷新' }}
        </GlassRefresh>
      </div>
    </PageHeader>

    <div class="xz-ui-desk xz-ui-desk--filters">
      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>查询条件</span>
          <small>taskRunId / traceId 均为可选</small>
        </div>
        <div class="filter-row">
          <input
            v-model="taskRunId"
            class="xz-input"
            type="text"
            placeholder="taskRunId（tsk_xxx）"
            @keyup.enter="loadEvents"
          />
          <input
            v-model="traceId"
            class="xz-input"
            type="text"
            placeholder="traceId（X-Trace-Id）"
            @keyup.enter="loadEvents"
          />
          <GlassButton type="button" class="xz-btn primary" :disabled="loading" @click="loadEvents">查询</GlassButton>
          <GlassButton type="button" class="xz-btn" @click="resetFilters">重置</GlassButton>
        </div>
      </GlassPanel>

      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>审计事件</span>
          <small>已加载 {{ events.length }} 条</small>
        </div>

        <div v-if="events.length === 0" class="xz-empty">
          {{ loading ? '加载中…' : '暂无审计事件' }}
        </div>

        <table v-else class="xz-table">
          <thead>
            <tr>
              <th>时间</th>
              <th>动作</th>
              <th>决策</th>
              <th>原因码</th>
              <th>任务 / 步骤</th>
              <th>traceId</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="event in events" :key="event.eventId">
              <td class="time-cell">{{ formatDateTime(event.createdAt) }}</td>
              <td class="xz-mono">{{ event.action }}</td>
              <td><StatusPill :status="event.decision" /></td>
              <td class="xz-mono">{{ event.reasonCode || '-' }}</td>
              <td>
                <div v-if="event.taskRunId" class="xz-mono">{{ event.taskRunId }}</div>
                <div v-if="event.stepId" class="xz-mono step-id">{{ event.stepId }}</div>
                <span v-if="!event.taskRunId && !event.stepId">-</span>
              </td>
              <td class="xz-mono trace-cell">{{ event.traceId }}</td>
            </tr>
          </tbody>
        </table>

        <div v-if="hasMore" class="load-more">
          <GlassButton type="button" class="xz-btn" :disabled="loadingMore" @click="loadMore">
            {{ loadingMore ? '加载中…' : '加载更多' }}
          </GlassButton>
        </div>
      </GlassPanel>
    </div>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.filter-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) auto auto;
  gap: 8px;
  align-items: center;
}

@media (max-width: 900px) {
  .filter-row {
    grid-template-columns: 1fr;
  }
}

.time-cell {
  white-space: nowrap;
  font-size: 12px;
  color: #cad5ee;
}

.trace-cell {
  max-width: 220px;
}

.step-id {
  color: #afbdd9;
  margin-top: 2px;
}

.load-more {
  margin-top: 12px;
  text-align: center;
}
</style>
