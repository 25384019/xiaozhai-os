<script setup lang="ts">
import GlassTaskSteps from '@/components/xiaozhai-ui/GlassTaskSteps.vue'
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassSelect from '@/components/xiaozhai-ui/GlassSelect.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import LoadingRows from '@/components/xiaozhai-ui/LoadingRows.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { http } from '@/api/http'
import { subscribeSse } from '@/api/sse'
import type { CursorPage, KbBase, TaskManualTodo, TaskRunView } from '@/api/types'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import StatusPill from '@/components/biz/StatusPill.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import { formatDateTime, toIsoOrNull } from '@/components/biz/format'
import '@/components/biz/biz.css'

interface TaskEventLogItem {
  seq: string
  event: string
  at: string
  summary: string
}

/** approval.required 事件载荷（Worker-Agent 提供的审批卡字段） */
interface ApprovalEventInfo {
  approvalId: string
  actionType: string
  targetId: string
  targetVersion?: number | null
  canonicalParamsHash: string
  impactSummary?: string
  expiresAt?: string
  stepId?: string
}

interface TaskArtifact {
  kind?: string
  docId?: string
  title?: string
  verified?: boolean
}

interface GrantBrief {
  grantId: string
  resourceDomain: string
  actionScope: string
}

const route = useRoute()
const feedback = useFeedback()

const todos = ref<TaskManualTodo[]>([])
const todoTitle = ref('')
const todoDueAt = ref('')
const todoBusyId = ref('')
const todoLoading = ref(false)
const addingTodo = ref(false)

const runs = ref<TaskRunView[]>([])
const runStatusFilter = ref('')
const runsLoading = ref(false)
const activeRun = ref<TaskRunView | null>(null)
const runEvents = ref<TaskEventLogItem[]>([])
const runActionBusy = ref('')
const runEventLastId = ref('')

const reconcileStepId = ref('')
const reconcileOutcome = ref<'CONFIRMED_APPLIED' | 'CONFIRMED_NOT_APPLIED' | 'ABANDON'>(
  'CONFIRMED_APPLIED'
)
const reconcileEvidence = ref('')
const reconciling = ref(false)

const goal = ref('')
const lastGoal = ref('')
const kbs = ref<KbBase[]>([])
const selectedKbIds = ref<string[]>([])
const creatingRun = ref(false)

const pendingApproval = ref<ApprovalEventInfo | null>(null)
const approvalComment = ref('')
const decidingApproval = ref(false)

const clarifyGoal = ref('')
const clarifyGrantIds = ref('')
const clarifying = ref(false)
const clarificationNeeded = ref(false)

let runController: AbortController | null = null

const openTodos = computed(() => todos.value.filter((item) => item.status === 'OPEN'))
const doneTodos = computed(() => todos.value.filter((item) => item.status !== 'OPEN'))
const needsReconcile = computed(() => activeRun.value?.status === 'PENDING_RECONCILE')

/** 终态集合：终态任务的站内通知已由调度器投递（notificationPending=false 时即为已送达） */
const TERMINAL_RUN_STATUS = ['SUCCEEDED', 'PARTIAL', 'FAILED', 'CANCELLED']

function isTerminalRun(status?: string): boolean {
  return !!status && TERMINAL_RUN_STATUS.includes(status)
}

const artifactItems = computed<TaskArtifact[]>(() => {
  const raw = activeRun.value?.artifacts
  return Array.isArray(raw) ? (raw as unknown as TaskArtifact[]) : []
})

function parsePayload(raw: string): Record<string, unknown> {
  if (!raw) return {}
  try {
    return JSON.parse(raw) as Record<string, unknown>
  } catch {
    return { raw }
  }
}

function summarizeEvent(eventName: string, raw: string): string {
  const payload = parsePayload(raw)
  const parts: string[] = []
  for (const key of ['status', 'toolKey', 'summary', 'sanitizedSummary', 'planVersion', 'errorCode', 'reasonCode', 'approvalId']) {
    const value = payload[key]
    if (value !== undefined && value !== null && typeof value !== 'object') {
      parts.push(`${key}=${String(value)}`)
    }
  }
  return parts.length > 0 ? parts.join(' · ') : raw.slice(0, 180) || eventName
}

async function loadTodos() {
  todoLoading.value = true
  try {
    const page = await http.get<CursorPage<TaskManualTodo>>('/api/v1/tasks/todos?limit=100')
    todos.value = page.items ?? []
  } catch (err) {
    feedback.push('error', `加载待办失败：${describeError(err)}`)
  } finally {
    todoLoading.value = false
  }
}

async function addTodo() {
  const title = todoTitle.value.trim()
  if (!title) {
    feedback.push('info', '请输入待办标题')
    return
  }
  addingTodo.value = true
  try {
    const created = await http.post<TaskManualTodo>('/api/v1/tasks/todos', {
      title,
      dueAt: toIsoOrNull(todoDueAt.value)
    })
    todos.value = [created, ...todos.value]
    todoTitle.value = ''
    todoDueAt.value = ''
    feedback.push('ok', '待办已创建（不会触发 AI）')
  } catch (err) {
    feedback.push('error', `创建待办失败：${describeError(err)}`)
  } finally {
    addingTodo.value = false
  }
}

async function toggleTodo(todo: TaskManualTodo) {
  todoBusyId.value = todo.todoId
  const nextStatus = todo.status === 'OPEN' ? 'DONE' : 'OPEN'
  try {
    const updated = await http.patch<TaskManualTodo>(
      `/api/v1/tasks/todos/${encodeURIComponent(todo.todoId)}`,
      { status: nextStatus }
    )
    const index = todos.value.findIndex((item) => item.todoId === todo.todoId)
    if (index >= 0) {
      todos.value[index] = updated
    }
    feedback.push('ok', '待办状态已更新（本地事务，不触发 AI）')
  } catch (err) {
    feedback.push('error', `更新待办失败：${describeError(err)}`)
  } finally {
    todoBusyId.value = ''
  }
}

let runListRequest = 0
let runDetailRequest = 0
let runSelection = 0

async function loadRuns() {
  const request = ++runListRequest
  runsLoading.value = true
  try {
    const params = new URLSearchParams({ limit: '50' })
    if (runStatusFilter.value) {
      params.set('status', runStatusFilter.value)
    }
    const page = await http.get<CursorPage<TaskRunView>>(`/api/v1/tasks/runs?${params.toString()}`)
    if (request === runListRequest) runs.value = page.items ?? []
  } catch (err) {
    if (request === runListRequest) feedback.push('error', `加载后台任务失败：${describeError(err)}`)
  } finally {
    if (request === runListRequest) runsLoading.value = false
  }
}

async function loadRunDetail(taskRunId: string) {
  const request = ++runDetailRequest
  try {
    const detail = await http.get<TaskRunView>(`/api/v1/tasks/runs/${encodeURIComponent(taskRunId)}`)
    if (request !== runDetailRequest) return false
    activeRun.value = detail
    return true
  } catch (err) {
    if (request === runDetailRequest) feedback.push('error', `加载任务详情失败：${describeError(err)}`)
    return false
  }
}

async function selectRun(taskRunId: string) {
  const selection = ++runSelection
  activeRun.value = null
  runController?.abort()
  runController = null
  runEvents.value = []
  runEventLastId.value = ''
  reconcileStepId.value = ''
  reconcileEvidence.value = ''
  const loaded = await loadRunDetail(taskRunId)
  if (selection === runSelection && loaded) {
    void subscribeRunEvents(taskRunId)
  }
}

async function subscribeRunEvents(taskRunId: string) {
  const controller = new AbortController()
  runController = controller
  await subscribeSse(`/api/v1/tasks/runs/${encodeURIComponent(taskRunId)}/events`, {
    lastEventId: runEventLastId.value || undefined,
    signal: controller.signal,
    onEvent: (event) => {
      const seq = event.id ?? ''
      if (seq) {
        runEventLastId.value = seq
      }
      runEvents.value = [
        ...runEvents.value,
        {
          seq,
          event: event.event,
          at: new Date().toISOString(),
          summary: summarizeEvent(event.event, event.data)
        }
      ]
      handleTaskEvent(taskRunId, event.event, event.data)
    },
    onError: (err) => {
      if (controller.signal.aborted) return
      feedback.push('error', `任务事件流中断：${describeError(err)}`)
    }
  })
}

const REFRESH_EVENTS = [
  'plan.updated',
  'step.dispatched',
  'step.succeeded',
  'step.failed',
  'step.skipped',
  'step.verification_failed',
  'step.reconcile_required',
  'approval.consumed',
  'approval.rejected',
  'approval.expired',
  'approval.mismatch',
  'task.paused',
  'task.resumed',
  'task.cancelled',
  'task.completed',
  'task.stream.end',
  'provider.switched'
]

function handleTaskEvent(taskRunId: string, eventName: string, raw: string) {
  const payload = parsePayload(raw)

  if (eventName === 'approval.required') {
    pendingApproval.value = {
      approvalId: String(payload.approvalId ?? ''),
      actionType: String(payload.actionType ?? 'UNKNOWN'),
      targetId: String(payload.targetId ?? ''),
      targetVersion: typeof payload.targetVersion === 'number' ? payload.targetVersion : null,
      canonicalParamsHash: String(payload.canonicalParamsHash ?? ''),
      impactSummary: typeof payload.impactSummary === 'string' ? payload.impactSummary : '',
      expiresAt: typeof payload.expiresAt === 'string' ? payload.expiresAt : '',
      stepId: typeof payload.stepId === 'string' ? payload.stepId : ''
    }
    feedback.push('info', '任务触发高风险写入，已弹出审批确认卡')
  }

  if (eventName === 'task.clarification_required') {
    clarificationNeeded.value = true
    feedback.push('info', '任务缺少目标或授权，请补充后继续')
  }

  if (REFRESH_EVENTS.includes(eventName)) {
    void loadRunDetail(taskRunId)
    void loadRuns()
  }
}

async function loadKbs() {
  try {
    const page = await http.get<CursorPage<KbBase>>('/api/v1/kb/bases?limit=100')
    kbs.value = page.items ?? []
  } catch {
    // 知识库列表失败不影响创建任务（后端会用默认知识库）
    kbs.value = []
  }
}

async function fetchActiveGrantIds(): Promise<string[]> {
  const page = await http.get<{ items: GrantBrief[] }>('/api/v1/auth/grants?status=ACTIVE&limit=100')
  return (page.items ?? [])
    .filter(
      (grant) =>
        grant.actionScope === 'WRITE' && (grant.resourceDomain === 'KB' || grant.resourceDomain === '*')
    )
    .map((grant) => grant.grantId)
}

async function createRun() {
  const text = goal.value.trim()
  if (!text) {
    feedback.push('info', '请填写 Agent 目标（含「笔记/写入/整理」会规划 kb.create_note）')
    return
  }
  creatingRun.value = true
  try {
    // AuthzPort 在 grantIds 为空时会拒绝执行；先取当前账号的 ACTIVE 写授权
    let grantIds: string[] = []
    try {
      grantIds = await fetchActiveGrantIds()
    } catch {
      grantIds = []
    }
    const body: Record<string, unknown> = { goal: text, grantIds }
    if (selectedKbIds.value.length > 0) {
      body.kbIds = selectedKbIds.value
    }
    const created = await http.post<TaskRunView>('/api/v1/tasks/runs', body)
    runs.value = [created, ...runs.value]
    lastGoal.value = text
    clarifyGoal.value = text
    goal.value = ''
    pendingApproval.value = null
    approvalComment.value = ''
    clarificationNeeded.value = false
    await selectRun(created.taskRunId)
    feedback.push(
      'ok',
      grantIds.length > 0
        ? `任务已创建（携带 ${grantIds.length} 条写授权），正在订阅事件流`
        : '任务已创建，但当前账号没有 ACTIVE 写授权，可能会进入 WAITING_CLARIFICATION'
    )
  } catch (err) {
    feedback.push('error', `创建任务失败：${describeError(err)}`)
  } finally {
    creatingRun.value = false
  }
}

function toggleKb(kbId: string) {
  selectedKbIds.value = selectedKbIds.value.includes(kbId)
    ? selectedKbIds.value.filter((item) => item !== kbId)
    : [...selectedKbIds.value, kbId]
}

async function decideTaskApproval(decision: 'APPROVED' | 'REJECTED') {
  const ticket = pendingApproval.value
  if (!ticket || !ticket.approvalId) return
  decidingApproval.value = true
  try {
    await http.post(
      `/api/v1/auth/approvals/${encodeURIComponent(ticket.approvalId)}/decision`,
      { decision, comment: approvalComment.value.trim() || undefined }
    )
    pendingApproval.value = null
    approvalComment.value = ''
    feedback.push('ok', decision === 'APPROVED' ? '已同意，调度器将在下一个轮询周期继续' : '已拒绝该高风险操作')
    if (activeRun.value) {
      void loadRunDetail(activeRun.value.taskRunId)
    }
  } catch (err) {
    feedback.push('error', `提交审批决定失败：${describeError(err)}`)
  } finally {
    decidingApproval.value = false
  }
}

async function submitClarification() {
  const run = activeRun.value
  if (!run) return
  const text = clarifyGoal.value.trim()
  if (!text) {
    feedback.push('info', '请补充任务目标')
    return
  }
  clarifying.value = true
  try {
    const grantIds = clarifyGrantIds.value
      .split(',')
      .map((item) => item.trim())
      .filter(Boolean)
    const updated = await http.post<TaskRunView>(
      `/api/v1/tasks/runs/${encodeURIComponent(run.taskRunId)}/clarification`,
      { goal: text, grantIds, kbIds: selectedKbIds.value, fileIds: [] }
    )
    activeRun.value = updated
    clarificationNeeded.value = false
    clarifyGrantIds.value = ''
    await loadRuns()
    feedback.push('ok', '已补充目标与授权，任务将继续')
  } catch (err) {
    feedback.push('error', `提交补充信息失败：${describeError(err)}`)
  } finally {
    clarifying.value = false
  }
}

async function retryWithGrants() {
  const run = activeRun.value
  if (!run) return
  clarifying.value = true
  try {
    const grantIds = await fetchActiveGrantIds()
    if (grantIds.length === 0) {
      feedback.push('info', '当前账号没有 ACTIVE 写授权，请先在「授权与审批」页签发')
      return
    }
    const goalText = clarifyGoal.value.trim() || lastGoal.value || '帮我写一篇笔记'
    const updated = await http.post<TaskRunView>(
      `/api/v1/tasks/runs/${encodeURIComponent(run.taskRunId)}/clarification`,
      { goal: goalText, grantIds, kbIds: selectedKbIds.value, fileIds: [] }
    )
    activeRun.value = updated
    clarificationNeeded.value = false
    await loadRuns()
    feedback.push('ok', `已重新提交 ${grantIds.length} 条 ACTIVE 授权，任务继续`)
  } catch (err) {
    feedback.push('error', `重新提交授权失败：${describeError(err)}`)
  } finally {
    clarifying.value = false
  }
}

async function runAction(action: 'pause' | 'resume' | 'cancel') {
  const run = activeRun.value
  if (!run) return
  runActionBusy.value = action
  try {
    const updated = await http.post<TaskRunView>(
      `/api/v1/tasks/runs/${encodeURIComponent(run.taskRunId)}/${action}`
    )
    activeRun.value = updated
    await loadRuns()
    feedback.push('ok', `已提交 ${action} 请求`)
  } catch (err) {
    feedback.push('error', `操作失败：${describeError(err)}`)
  } finally {
    runActionBusy.value = ''
  }
}

async function submitReconcile() {
  const run = activeRun.value
  if (!run) return
  if (!reconcileStepId.value.trim()) {
    feedback.push('info', '请填写需要核对的 stepId')
    return
  }
  if (!reconcileEvidence.value.trim()) {
    feedback.push('info', '必须填写核对证据（evidence）')
    return
  }
  reconciling.value = true
  try {
    const updated = await http.post<TaskRunView>(
      `/api/v1/tasks/runs/${encodeURIComponent(run.taskRunId)}/reconcile`,
      {
        stepId: reconcileStepId.value.trim(),
        outcome: reconcileOutcome.value,
        evidence: reconcileEvidence.value.trim()
      }
    )
    activeRun.value = updated
    await loadRuns()
    feedback.push('ok', '核对结论已提交（未知写入不会被盲目重试）')
  } catch (err) {
    feedback.push('error', `提交核对失败：${describeError(err)}`)
  } finally {
    reconciling.value = false
  }
}

function fillReconcileStep(stepId: string) {
  reconcileStepId.value = stepId
}

onMounted(async () => {
  await Promise.all([loadTodos(), loadRuns(), loadKbs()])
  const queryRunId = route.query.runId
  if (typeof queryRunId === 'string' && queryRunId.trim()) {
    await selectRun(queryRunId.trim())
  }
})

onBeforeUnmount(() => {
  runListRequest++
  runDetailRequest++
  runSelection++
  runController?.abort()
})
</script>

<template>
  <div class="xz-page">
    <PageHeader title="任务与 Agent" description="查看待办和后台执行进度。">
      <div class="xz-row">
        <GlassRefresh type="button" class="xz-btn" :busy="todoLoading" @click="loadTodos">刷新待办</GlassRefresh>
        <GlassRefresh type="button" class="xz-btn" :busy="runsLoading" @click="loadRuns">刷新任务</GlassRefresh>
      </div>
    </PageHeader>

    <div class="mission-desk">
      <div class="mission-queue">
      <GlassPanel class="xz-panel mission-compose">
        <div class="xz-panel-title">
          <span>新建 Agent 任务</span>
        </div>
        <div class="create-run">
          <textarea
            v-model="goal"
            class="xz-textarea"
            rows="3"
            aria-label="任务目标"
            placeholder="例如：帮我写一篇笔记，总结今天的评审结论"
          />
          <div class="create-run-side">
            <div v-if="kbs.length > 0" class="kb-picks">
              <span class="tool-label">目标知识库：</span>
              <label v-for="kb in kbs" :key="kb.kbId" class="xz-check">
                <input type="checkbox" :checked="selectedKbIds.includes(kb.kbId)" @change="toggleKb(kb.kbId)" />
                {{ kb.name }}
              </label>
            </div>
            <GlassButton type="button" class="xz-btn primary" :disabled="creatingRun" @click="createRun">
              {{ creatingRun ? '创建中…' : '创建任务' }}
            </GlassButton>
          </div>
        </div>
      </GlassPanel>
      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>后台任务</span>
          <div class="xz-row">
            <GlassSelect
              v-model="runStatusFilter"
              compact
              aria-label="后台任务状态筛选"
              :options="[
                { value: '', label: '全部状态' },
                { value: 'QUEUED', label: '排队中' },
                { value: 'RUNNING', label: '执行中' },
                { value: 'SUCCEEDED', label: '已完成' },
                { value: 'PARTIAL', label: '部分完成' },
                { value: 'FAILED', label: '失败' },
                { value: 'PENDING_RECONCILE', label: '待核对' },
                { value: 'CANCELLED', label: '已取消' }
              ]"
              @change="loadRuns"
            />
          </div>
        </div>

        <LoadingRows v-if="runsLoading && runs.length === 0" label="正在加载后台任务" />
        <div v-else-if="runs.length === 0" class="xz-empty">暂无后台任务</div>
        <table v-else class="xz-table run-list-table">
          <thead>
            <tr>
              <th>任务</th>
              <th>状态</th>
              <th>创建时间</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="run in runs"
              :key="run.taskRunId"
              :class="{ active: activeRun?.taskRunId === run.taskRunId }"
              class="run-row"
              @click="selectRun(run.taskRunId)"
            >
              <td>
                <GlassButton type="button" class="run-id" :title="run.taskRunId" @click.stop="selectRun(run.taskRunId)">
                  {{ run.taskRunId }}
                </GlassButton>
                <div v-if="run.subStatus" class="run-sub">{{ run.subStatus }}</div>
                <div v-if="run.notificationPending" class="run-notify-pending">通知待投递</div>
              </td>
              <td><StatusPill :status="run.status" /></td>
              <td class="run-time">{{ formatDateTime(run.createdAt) }}</td>
            </tr>
          </tbody>
        </table>
      </GlassPanel>
      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>待办</span>
        </div>

        <div class="todo-form">
          <input
            v-model="todoTitle"
            class="xz-input"
            type="text"
            placeholder="待办标题"
            @keyup.enter="addTodo"
          />
          <input v-model="todoDueAt" class="xz-input" type="datetime-local" />
          <GlassButton type="button" class="xz-btn primary" :disabled="addingTodo" @click="addTodo">
            {{ addingTodo ? '创建中…' : '新增待办' }}
          </GlassButton>
        </div>

        <LoadingRows v-if="todoLoading && todos.length === 0" label="正在加载待办" />
        <div v-else-if="todos.length === 0" class="xz-empty">暂无待办</div>
        <template v-else>
          <div class="todo-group-title">未完成（{{ openTodos.length }}）</div>
          <ul class="todo-list">
            <li v-for="todo in openTodos" :key="todo.todoId">
              <label class="xz-check">
                <input type="checkbox" :checked="false" :disabled="todoBusyId === todo.todoId" @change="toggleTodo(todo)" />
                <span class="todo-title">{{ todo.title }}</span>
              </label>
              <span class="todo-due">{{ todo.dueAt ? formatDateTime(todo.dueAt) : '无截止时间' }}</span>
            </li>
          </ul>

          <div class="todo-group-title">已完成（{{ doneTodos.length }}）</div>
          <ul class="todo-list done">
            <li v-for="todo in doneTodos" :key="todo.todoId">
              <label class="xz-check">
                <input type="checkbox" :checked="true" :disabled="todoBusyId === todo.todoId" @change="toggleTodo(todo)" />
                <span class="todo-title">{{ todo.title }}</span>
              </label>
              <StatusPill :status="todo.status" />
            </li>
          </ul>
        </template>
      </GlassPanel>
      </div>
      <GlassPanel class="xz-panel mission-detail">
        <div class="xz-panel-title">
          <span>任务详情</span>
          <small v-if="activeRun">{{ activeRun.taskRunId }}</small>
        </div>

        <div v-if="!activeRun" class="mission-empty">
          <span class="mission-empty-mark" aria-hidden="true">◎</span>
          <strong>选择一项后台任务</strong>
          <p>执行步骤、结果和事件会显示在这里。</p>
        </div>

        <template v-else>
          <div class="run-head">
            <StatusPill :status="activeRun.status" />
            <span v-if="activeRun.subStatus" class="xz-pill warn">{{ activeRun.subStatus }}</span>
            <span class="run-meta">创建于 {{ formatDateTime(activeRun.createdAt) }}</span>
            <span v-if="activeRun.planVersion" class="run-meta">planVersion {{ activeRun.planVersion }}</span>
            <span v-if="activeRun.latestSeq" class="run-meta">latestSeq {{ activeRun.latestSeq }}</span>
            <span v-if="activeRun.errorCode" class="xz-pill danger">{{ activeRun.errorCode }}</span>
            <!-- 站内通知状态：终态任务由调度器投递通知；pending 表示尚未送达、下一轮自动补投 -->
            <span v-if="activeRun.notificationPending" class="xz-pill warn" title="终态通知尚未送达，调度器下一轮会自动补投">
              通知待投递
            </span>
            <span v-else-if="isTerminalRun(activeRun.status)" class="xz-pill ok">站内通知已投递</span>
            <router-link class="task-link run-notify-link" to="/workspace">通知中心 →</router-link>
          </div>

          <div class="run-actions">
            <GlassButton
              type="button"
              class="xz-btn small"
              :disabled="runActionBusy === 'pause'"
              @click="runAction('pause')"
            >
              暂停
            </GlassButton>
            <GlassButton
              type="button"
              class="xz-btn small"
              :disabled="runActionBusy === 'resume'"
              @click="runAction('resume')"
            >
              继续
            </GlassButton>
            <GlassButton
              type="button"
              class="xz-btn small danger"
              :disabled="runActionBusy === 'cancel'"
              @click="runAction('cancel')"
            >
              取消
            </GlassButton>
            <span class="run-actions-hint">暂停只阻止新步骤；在途写入需配合下方核对。</span>
          </div>

          <!-- 高风险审批确认卡：approval.required 事件弹出 -->
          <article v-if="pendingApproval" class="task-approval">
            <div class="task-approval-head">
              <span class="task-approval-title">⚠ 高风险操作待确认</span>
              <router-link class="task-link" to="/approvals">在审批中心查看 →</router-link>
            </div>
            <div class="task-approval-grid">
              <span class="approval-label">动作类型</span>
              <span class="approval-value xz-mono">{{ pendingApproval.actionType }}</span>
              <span class="approval-label">目标</span>
              <span class="approval-value xz-mono">
                {{ pendingApproval.targetId === '*' ? '默认知识库' : pendingApproval.targetId }}
                <template v-if="pendingApproval.targetVersion"> · v{{ pendingApproval.targetVersion }}</template>
              </span>
              <span class="approval-label">步骤</span>
              <span class="approval-value xz-mono">{{ pendingApproval.stepId || '-' }}</span>
              <span class="approval-label">影响</span>
              <span class="approval-value">{{ pendingApproval.impactSummary || '未提供' }}</span>
              <span class="approval-label">参数指纹</span>
              <span class="approval-value xz-mono">{{ pendingApproval.canonicalParamsHash }}</span>
              <span class="approval-label">过期时间</span>
              <span class="approval-value xz-mono">{{ formatDateTime(pendingApproval.expiresAt) }}</span>
            </div>
            <div class="task-approval-actions">
              <input
                v-model="approvalComment"
                class="xz-input"
                type="text"
                maxlength="500"
                placeholder="裁决备注（可选，≤500 字）"
              />
              <GlassButton
                type="button"
                class="xz-btn primary"
                :disabled="decidingApproval"
                @click="decideTaskApproval('APPROVED')"
              >
                同意并执行
              </GlassButton>
              <GlassButton
                type="button"
                class="xz-btn danger"
                :disabled="decidingApproval"
                @click="decideTaskApproval('REJECTED')"
              >
                拒绝
              </GlassButton>
            </div>
          </article>

          <!-- 目标/授权补充：WAITING_CLARIFICATION 时使用 -->
          <div
            v-if="clarificationNeeded || activeRun.subStatus === 'WAITING_CLARIFICATION'"
            class="clarify-box"
          >
            <div class="sub-title">补充目标与授权（WAITING_CLARIFICATION）</div>
            <p class="clarify-tip">
              缺少目标或 ACTIVE 授权时任务不会继续执行；新增授权需要你在这里显式确认。
            </p>
            <div class="clarify-form">
              <label class="xz-label">
                <span>补充目标</span>
                <input v-model="clarifyGoal" class="xz-input" type="text" placeholder="例如：写入 Alice 个人知识库" />
              </label>
              <label class="xz-label">
                <span>授权 grantIds（逗号分隔）</span>
                <input v-model="clarifyGrantIds" class="xz-input" type="text" placeholder="grt_xxx,grt_yyy" />
              </label>
              <GlassButton type="button" class="xz-btn primary" :disabled="clarifying" @click="submitClarification">
                {{ clarifying ? '提交中…' : '提交并继续' }}
              </GlassButton>
              <GlassButton type="button" class="xz-btn" :disabled="clarifying" @click="retryWithGrants">
                重新获取 ACTIVE 授权并继续
              </GlassButton>
            </div>
          </div>

          <div class="run-columns">
            <div class="run-col">
              <GlassTaskSteps :steps="activeRun.steps ?? []" @reconcile="fillReconcileStep" />

              <template v-if="artifactItems.length > 0">
                <div class="sub-title">产物（重读核验）</div>
                <ul class="artifact-list">
                  <li v-for="(artifact, index) in artifactItems" :key="`${artifact.docId || 'artifact'}-${index}`">
                    <span class="xz-pill" :class="artifact.verified ? 'ok' : 'warn'">
                      {{ artifact.verified ? 'VERIFIED' : 'UNVERIFIED' }}
                    </span>
                    <span class="artifact-title">{{ artifact.title || artifact.kind || '产物' }}</span>
                    <router-link
                      v-if="artifact.docId"
                      class="task-link"
                      :to="{ path: '/kb', query: { docId: artifact.docId } }"
                    >
                      {{ artifact.docId }} → 在知识库打开
                    </router-link>
                  </li>
                </ul>
              </template>
            </div>

            <div class="run-col">
              <div class="sub-title">事件流（SSE）</div>
              <div v-if="runEvents.length === 0" class="xz-empty">等待事件…</div>
              <ul v-else class="event-list">
                <li v-for="(item, index) in runEvents" :key="`${item.seq}-${index}`">
                  <span class="xz-mono">{{ item.seq ? `#${item.seq}` : '#' }}</span>
                  <span class="event-name">{{ item.event }}</span>
                  <span class="event-summary">{{ item.summary }}</span>
                  <span class="event-time">{{ formatDateTime(item.at) }}</span>
                </li>
              </ul>
            </div>
          </div>

          <div v-if="needsReconcile" class="reconcile-box">
            <div class="sub-title">人工核对（PENDING_RECONCILE）</div>
            <p class="reconcile-tip">
              未知写入不得盲目重试：请先核实产物是否真的落地，再提交结论与证据。
            </p>
            <div class="reconcile-form">
              <label class="xz-label">
                <span>stepId</span>
                <input v-model="reconcileStepId" class="xz-input" type="text" placeholder="stp_xxx" />
              </label>
              <label class="xz-label">
                <span>结论</span>
                <GlassSelect
                  v-model="reconcileOutcome"
                  aria-label="核对结论"
                  :options="[
                    { value: 'CONFIRMED_APPLIED', label: 'CONFIRMED_APPLIED（确认已写入）' },
                    { value: 'CONFIRMED_NOT_APPLIED', label: 'CONFIRMED_NOT_APPLIED（确认未写入）' },
                    { value: 'ABANDON', label: 'ABANDON（放弃该步骤）' }
                  ]"
                />
              </label>
              <label class="xz-label reconcile-evidence">
                <span>证据（必填）</span>
                <input
                  v-model="reconcileEvidence"
                  class="xz-input"
                  type="text"
                  placeholder="例如：已在知识库看到 doc_xxx 且内容一致"
                />
              </label>
              <GlassButton type="button" class="xz-btn primary" :disabled="reconciling" @click="submitReconcile">
                {{ reconciling ? '提交中…' : '提交核对结论' }}
              </GlassButton>
            </div>
          </div>
        </template>
      </GlassPanel>
    </div>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.mission-desk {
  display: grid;
  grid-template-columns: minmax(315px, .83fr) minmax(0, 1.47fr);
  align-items: start;
  gap: 18px;
}
.mission-queue { display: grid; min-width: 0; gap: 14px; }
.mission-detail { min-height: 440px; min-width: 0; }
.mission-compose {
  background: linear-gradient(145deg, var(--accent-soft), transparent 65%), var(--surface) !important;
  border-color: var(--accent-line) !important;
}
.mission-compose .create-run { display: grid; }
.run-list-table { table-layout: fixed; }
.run-list-table th:nth-child(1) { width: 37%; }
.run-list-table th:nth-child(2) { width: 29%; }
.run-list-table th:nth-child(3) { width: 34%; }
.run-id {
  display: block;
  width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  padding: 0;
  border: 0;
  background: none;
  color: var(--accent-ink);
  font: inherit;
  text-align: left;
  white-space: nowrap;
  cursor: pointer;
}
.mission-queue .todo-form { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); }
.mission-queue .todo-form .xz-btn { justify-self: start; }
.mission-empty {
  min-height: 323px;
  display: grid;
  place-content: center;
  justify-items: center;
  gap: 9px;
  text-align: center;
}
.mission-empty p { margin: 0; color: var(--muted); }
.mission-empty-mark {
  display: grid;
  width: 58px;
  height: 58px;
  margin-bottom: 8px;
  place-items: center;
  border: 1px solid var(--accent-line);
  border-radius: 18px;
  background: var(--lens);
  box-shadow: var(--lens-shadow);
  color: var(--accent-ink);
  font-size: 29px;
}


.create-run {
  display: flex;
  gap: 12px;
  align-items: stretch;
}

.create-run .xz-textarea {
  flex: 1;
  min-height: 58px;
}

.create-run-side {
  display: flex;
  flex-direction: column;
  gap: 8px;
  justify-content: space-between;
  min-width: 240px;
}

.kb-picks {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 11px;
  color: var(--muted);
}

.tool-label {
  color: var(--muted);
}


.task-approval {
  margin-bottom: 12px;
  padding: 12px;
  border: 1px solid var(--danger-line);
  background: var(--danger-bg);
  border-radius: 11px;
}

.task-approval-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 8px;
}

.task-approval-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--danger);
}

.task-approval-grid {
  display: grid;
  grid-template-columns: 80px minmax(0, 1fr);
  gap: 6px 10px;
  font-size: 12px;
}

.approval-label {
  color: var(--muted);
}

.approval-value {
  color: var(--ink);
  word-break: break-word;
}

.task-approval-actions {
  margin-top: 10px;
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.task-approval-actions .xz-input {
  flex: 1;
  min-width: 180px;
}

.clarify-box {
  margin-bottom: 12px;
  padding: 12px;
  border: 1px solid var(--warn-line);
  background: var(--warn-bg);
  border-radius: 11px;
}

.clarify-tip {
  margin: 0 0 10px;
  font-size: 11px;
  color: var(--warn);
  line-height: 1.6;
}

.clarify-form {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr) auto;
  gap: 10px;
  align-items: end;
}

@media (max-width: 1000px) {
  .create-run,
  .clarify-form {
    grid-template-columns: 1fr;
    flex-direction: column;
  }
}

.todo-form {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 12px;
}

.todo-group-title {
  font-size: 11px;
  color: var(--muted);
  margin: 10px 0 4px;
  font-weight: 600;
}

.todo-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.todo-list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 10px;
  border: 1px solid var(--line);
  background: var(--soft);
  border-radius: 9px;
}

.todo-list.done .todo-title {
  text-decoration: line-through;
  color: var(--muted);
}

.todo-title {
  font-size: 12px;
  color: var(--ink);
  word-break: break-word;
}

.todo-due {
  font-size: 10px;
  color: var(--muted);
  white-space: nowrap;
}

.filter-select {
  width: auto;
  min-width: 130px;
  padding: 4px 8px;
  font-size: 12px;
}

.run-row {
  cursor: pointer;
}

.run-sub {
  font-size: 10px;
  color: var(--warn);
  margin-top: 2px;
}

.run-notify-pending {
  font-size: 10px;
  color: var(--warn);
  margin-top: 2px;
}

.run-notify-link {
  font-size: 11px;
}

.run-time {
  white-space: nowrap;
  font-size: 11px;
  color: var(--muted);
}

.run-head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.run-meta {
  font-size: 11px;
  color: var(--muted);
}

.run-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.run-actions-hint {
  font-size: 11px;
  color: var(--muted);
}

.run-columns {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.run-col {
  min-width: 0;
}

.sub-title {
  font-size: 12px;
  font-weight: 600;
  color: var(--ink);
  margin: 6px 0 8px;
}

.artifact-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.artifact-list li {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 7px 9px;
  border: 1px solid var(--line);
  background: var(--soft);
  border-radius: 8px;
  font-size: 12px;
}

.artifact-title {
  font-weight: 600;
  color: var(--ink);
}

.event-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: 320px;
  overflow-y: auto;
}

.event-list li {
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding: 6px 9px;
  border-left: 2px solid var(--accent-line);
  background: var(--soft);
  border-radius: 0 7px 7px 0;
  font-size: 11px;
}

.event-name {
  font-weight: 600;
  color: var(--accent-ink);
  white-space: nowrap;
}

.event-summary {
  flex: 1;
  min-width: 0;
  color: var(--secondary);
  word-break: break-word;
}

.event-time {
  color: var(--muted);
  white-space: nowrap;
}

.reconcile-box {
  margin-top: 14px;
  padding: 12px;
  border: 1px solid var(--warn-line);
  background: var(--warn-bg);
  border-radius: 10px;
}

.reconcile-tip {
  margin: 0 0 10px;
  font-size: 11px;
  color: var(--warn);
  line-height: 1.6;
}

.reconcile-form {
  display: grid;
  grid-template-columns: 180px 220px minmax(0, 1fr) auto;
  gap: 10px;
  align-items: end;
}

@media (max-width: 1100px) {
  .reconcile-form {
    grid-template-columns: 1fr;
  }
}
</style>
