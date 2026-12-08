<script setup lang="ts">
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassSelect from '@/components/xiaozhai-ui/GlassSelect.vue'
import GlassAccordion from '@/components/xiaozhai-ui/GlassAccordion.vue'
import GlassThinking from '@/components/xiaozhai-ui/GlassThinking.vue'
import GlassSend from '@/components/xiaozhai-ui/GlassSend.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import PrecisionSegmented from '@/components/xiaozhai-ui/PrecisionSegmented.vue'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createPelagicOcean } from '@/components/xiaozhai-ui/pelagicOcean'
import { http } from '@/api/http'
import { subscribeSse } from '@/api/sse'
import type {
  ApprovalTicket,
  ChatMessage,
  ChatSession,
  CitationSnippet,
  CursorPage,
  KbBase,
  ProviderConfigView,
  SendMessageResponse
} from '@/api/types'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import GlassTooltip from '@/components/xiaozhai-ui/GlassTooltip.vue'
import MarkdownPreview from '@/components/biz/MarkdownPreview.vue'
import StatusPill from '@/components/biz/StatusPill.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import { formatDateTime } from '@/components/biz/format'
import '@/components/biz/biz.css'

interface StreamPayload {
  seq?: number
  messageId?: string
  delta?: string
  text?: string
  citations?: CitationSnippet[]
  finishReason?: string
  reasonCode?: string
  status?: string
}

interface TaskEventLogItem {
  seq: string
  event: string
  at: string
  summary: string
}

interface ActiveStream {
  messageId: string
  url: string
  lastEventId: string
}

/** 后端 ApprovalTicket 可能额外带任务定位字段，前端按可选扩展展示 */
interface ApprovalTicketView extends ApprovalTicket {
  taskRunId?: string
  stepId?: string
  createdAt?: string
}

const feedback = useFeedback()

const sessions = ref<ChatSession[]>([])
const activeSessionId = ref('')
const messages = ref<ChatMessage[]>([])
const draft = ref('')
const mode = ref<'QA' | 'AGENT'>('QA')
const sending = ref(false)
let messageLoad: AbortController | undefined
let disposed = false
const loadingMessages = ref(false)

const kbs = ref<KbBase[]>([])
const boundKbIds = ref<string[]>([])
const providers = ref<ProviderConfigView[]>([])
const providerId = ref('')
const model = ref('')

const approvals = ref<ApprovalTicketView[]>([])
const decisionComment = ref('')

const activeStream = ref<ActiveStream | null>(null)
const streamBroken = ref(false)
const activeCitation = ref<CitationSnippet | null>(null)
const messageScroll = ref<HTMLDivElement | null>(null)

const taskRunId = ref('')
const taskEvents = ref<TaskEventLogItem[]>([])

const buffers = new Map<string, string>()
let typeTimer: number | null = null
let scrollTimer: number | null = null
let streamController: AbortController | null = null
let taskController: AbortController | null = null

const activeSession = computed(
  () => sessions.value.find((item) => item.sessionId === activeSessionId.value) ?? null
)

const streamingMessage = computed(
  () => messages.value.find((item) => item.status === 'STREAMING') ?? null
)

const canCancel = computed(
  () => Boolean(streamingMessage.value) && Boolean(activeStream.value)
)

const historyOpen = ref(false)
const oceanCanvas = ref<HTMLCanvasElement | null>(null)
const composerEl = ref<HTMLElement | null>(null)
const oceanMotion = ref(true)
const suggestions = [
  '总结知识库里的核心笔记',
  '整理今日待办与学习计划',
  '起草本周项目进展周报',
  '检查最近一次任务的执行结果'
]

const isIdle = computed(
  () => messages.value.length === 0 && !loadingMessages.value && approvals.value.length === 0
)

let ocean: ReturnType<typeof createPelagicOcean>
let oceanRaf = 0
let oceanLast = 0
let oceanElapsed = 0
let oceanResize: ResizeObserver | undefined
let oceanPointer: { x: number; y: number } | null = null

function stepOcean(ts: number) {
  const dt = oceanLast ? Math.min(0.05, (ts - oceanLast) / 1000) : 0
  oceanLast = ts
  oceanElapsed += dt
  ocean?.draw(oceanElapsed, dt, oceanPointer)
  oceanRaf = requestAnimationFrame(stepOcean)
}

function syncOceanPlayback() {
  cancelAnimationFrame(oceanRaf)
  oceanRaf = 0
  oceanLast = 0
  if (!ocean || document.hidden) return
  if (!oceanMotion.value || window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
    ocean.resize()
    ocean.draw(oceanElapsed, 0, null)
    return
  }
  ocean.resize()
  oceanRaf = requestAnimationFrame(stepOcean)
}

function toggleOceanMotion() {
  oceanMotion.value = !oceanMotion.value
  syncOceanPlayback()
}

function onOceanPointerMove(e: PointerEvent) {
  if (!oceanMotion.value || e.pointerType === 'touch') return
  const el = e.currentTarget as HTMLElement
  const rect = el.getBoundingClientRect()
  oceanPointer = { x: e.clientX - rect.left, y: e.clientY - rect.top }
}

function onOceanPointerLeave() {
  oceanPointer = null
}

function useSuggestion(text: string) {
  draft.value = text
}

function pickSession(sessionId: string) {
  historyOpen.value = false
  void selectSession(sessionId)
}

let lastComposerY: number | null = null
let composerAnim: Animation | null = null

watch(isIdle, async (next, prev) => {
  const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches
  if (composerEl.value && prev !== undefined && next !== prev && !reduced) {
    lastComposerY = composerEl.value.getBoundingClientRect().top
  } else {
    lastComposerY = null
  }
  await nextTick()
  if (composerEl.value && lastComposerY !== null && !reduced) {
    const dy = lastComposerY - composerEl.value.getBoundingClientRect().top
    if (Math.abs(dy) > 2) {
      composerAnim?.cancel()
      composerAnim = composerEl.value.animate(
        [{ transform: `translateY(${dy}px)` }, { transform: 'translateY(0)' }],
        { duration: 420, easing: 'cubic-bezier(.18, .78, .25, 1)' }
      )
    }
  }
  lastComposerY = null
  syncOceanPlayback()
})

function shortRef(id: string): string {
  if (!id || id.length <= 18) return id
  return `${id.slice(0, 8)}…${id.slice(-4)}`
}

function parsePayload(raw: string): StreamPayload {
  if (!raw) return {}
  try {
    return JSON.parse(raw) as StreamPayload
  } catch {
    return { delta: raw }
  }
}

function summarizeEvent(eventName: string, raw: string): string {
  const payload = parsePayload(raw)
  const parts: string[] = []
  const keys: Array<keyof StreamPayload> = ['status', 'finishReason', 'reasonCode']
  keys.forEach((key) => {
    const value = payload[key]
    if (value !== undefined && value !== null) {
      parts.push(`${String(key)}=${String(value)}`)
    }
  })
  if (parts.length > 0) return parts.join(' · ')
  return raw ? raw.slice(0, 160) : eventName
}

async function scrollToBottom() {
  await nextTick()
  const el = messageScroll.value
  if (el) {
    el.scrollTop = el.scrollHeight
  }
}

function scheduleScroll() {
  if (scrollTimer !== null) return
  scrollTimer = window.setTimeout(() => {
    scrollTimer = null
    void scrollToBottom()
  }, 70)
}

function startTypewriter() {
  if (typeTimer !== null) return
  typeTimer = window.setInterval(() => {
    let pending = false
    buffers.forEach((buffer, messageId) => {
      if (!buffer) return
      pending = true
      const target = messages.value.find((item) => item.messageId === messageId)
      const take = buffer.slice(0, 2)
      buffers.set(messageId, buffer.slice(2))
      if (target) {
        target.contentText += take
      }
    })
    if (pending) {
      scheduleScroll()
    } else {
      stopTypewriter()
    }
  }, 20)
}

function stopTypewriter() {
  if (typeTimer !== null) {
    window.clearInterval(typeTimer)
    typeTimer = null
  }
}

function flushBuffers() {
  buffers.forEach((buffer, messageId) => {
    const target = messages.value.find((item) => item.messageId === messageId)
    if (target && buffer) {
      target.contentText += buffer
    }
  })
  buffers.clear()
}

function enqueueText(messageId: string, text: string) {
  buffers.set(messageId, (buffers.get(messageId) ?? '') + text)
  startTypewriter()
}

function applySnapshot(snapshot: ChatMessage) {
  const index = messages.value.findIndex((item) => item.messageId === snapshot.messageId)
  if (index >= 0) {
    messages.value[index] = { ...messages.value[index], ...snapshot }
  } else {
    messages.value = [...messages.value, snapshot]
  }
}

function handleChatEvent(messageId: string, eventName: string, raw: string) {
  const target = messages.value.find((item) => item.messageId === messageId)
  const payload = parsePayload(raw)
  const type = (eventName || 'message').toLowerCase()

  if (type === 'text.delta' || type === 'delta') {
    const delta = payload.delta ?? payload.text ?? ''
    if (delta) enqueueText(messageId, delta)
    return
  }

  if (type === 'message') {
    // 后端未显式命名事件时按 delta 处理
    const delta = payload.delta ?? payload.text ?? ''
    if (delta) enqueueText(messageId, delta)
    return
  }

  if (type === 'citation.attached' || type === 'citation') {
    if (target && Array.isArray(payload.citations)) {
      target.citations = payload.citations
    }
    return
  }

  if (type === 'usage') {
    return
  }

  if (type === 'done' || type === 'stream.completed') {
    flushBuffers()
    stopTypewriter()
    if (target) {
      target.status = 'COMPLETED'
    }
    activeStream.value = null
    streamBroken.value = false
    void loadSessions()
    return
  }

  if (type === 'error' || type === 'stream.interrupted' || type === 'interrupted') {
    // 用户主动取消后到达的终态事件不应再弹"断流"重试条
    if (target && (target.status === 'CANCELLED' || target.status === 'COMPLETED')) {
      return
    }
    flushBuffers()
    stopTypewriter()
    if (target && target.status === 'STREAMING') {
      target.status = 'INTERRUPTED'
    }
    streamBroken.value = true
    return
  }

  if (type === 'cursor.expired') {
    streamBroken.value = true
    void refreshMessage(messageId)
  }
}

async function consumeStream(stream: ActiveStream) {
  const controller = new AbortController()
  streamController = controller
  await subscribeSse(stream.url, {
    lastEventId: stream.lastEventId || undefined,
    signal: controller.signal,
    onEvent: (event) => {
      if (!activeStream.value || activeStream.value.messageId !== stream.messageId) return
      if (event.id) {
        activeStream.value.lastEventId = event.id
      }
      handleChatEvent(stream.messageId, event.event, event.data)
    },
    onError: (err) => {
      if (controller.signal.aborted) return
      streamBroken.value = true
      flushBuffers()
      stopTypewriter()
      feedback.push('error', `流式连接中断：${describeError(err)}`)
      const target = messages.value.find((item) => item.messageId === stream.messageId)
      if (target && target.status === 'STREAMING') {
        target.status = 'INTERRUPTED'
      }
    },
    onDone: () => {
      const target = messages.value.find((item) => item.messageId === stream.messageId)
      if (target && target.status === 'STREAMING') {
        // 服务端关闭但未收到 done 事件：保留已收内容并提示可续传
        flushBuffers()
        stopTypewriter()
        target.status = 'INTERRUPTED'
        streamBroken.value = true
      }
    }
  })
}

function abortStream() {
  if (streamController) {
    streamController.abort()
    streamController = null
  }
}

function beginStream(messageId: string, url: string) {
  abortStream()
  const stream: ActiveStream = { messageId, url, lastEventId: '' }
  activeStream.value = stream
  streamBroken.value = false
  void consumeStream(stream)
}

async function retryStream() {
  const stream = activeStream.value
  if (!stream) {
    feedback.push('info', '没有可续传的流，请重新发送消息')
    return
  }
  const target = messages.value.find((item) => item.messageId === stream.messageId)
  if (target) {
    target.status = 'STREAMING'
  }
  streamBroken.value = false
  await consumeStream(stream)
}

async function refreshMessage(messageId: string) {
  try {
    const snapshot = await http.get<ChatMessage>(`/api/v1/chat/messages/${encodeURIComponent(messageId)}`)
    applySnapshot(snapshot)
    feedback.push('ok', '已同步消息快照')
  } catch (err) {
    feedback.push('error', `同步消息快照失败：${describeError(err)}`)
  }
}

async function refreshFailedMessage() {
  const stream = activeStream.value
  if (!stream) return
  await refreshMessage(stream.messageId)
}

async function cancelGeneration() {
  const stream = activeStream.value
  if (!stream) return
  try {
    const snapshot = await http.post<ChatMessage>(
      `/api/v1/chat/messages/${encodeURIComponent(stream.messageId)}/cancel`
    )
    abortStream()
    flushBuffers()
    stopTypewriter()
    applySnapshot(snapshot)
    activeStream.value = null
    streamBroken.value = false
    feedback.push('info', '已取消生成，保留已生成的部分文本')
  } catch (err) {
    feedback.push('error', `取消失败：${describeError(err)}`)
  }
}

async function loadSessions() {
  try {
    const page = await http.get<CursorPage<ChatSession>>('/api/v1/chat/sessions?limit=50')
    sessions.value = page.items ?? []
    if (sessions.value.length === 0) {
      activeSessionId.value = ''
      messages.value = []
      return
    }
    const stillExists = sessions.value.some((item) => item.sessionId === activeSessionId.value)
    if (!stillExists) {
      await selectSession(sessions.value[0].sessionId)
    }
  } catch (err) {
    feedback.push('error', `加载会话列表失败：${describeError(err)}`)
  }
}

async function loadMessages() {
  const sessionId = activeSessionId.value
  if (!sessionId || disposed) return
  messageLoad?.abort()
  const request = new AbortController()
  messageLoad = request
  loadingMessages.value = true
  try {
    const page = await http.get<CursorPage<ChatMessage>>(
      `/api/v1/chat/sessions/${encodeURIComponent(sessionId)}/messages?limit=100`,
      { signal: request.signal }
    )
    if (request.signal.aborted || activeSessionId.value !== sessionId) return
    messages.value = page.items ?? []
    await scrollToBottom()
  } catch (err) {
    if (!request.signal.aborted && activeSessionId.value === sessionId) {
      feedback.push('error', `加载消息失败：${describeError(err)}`)
    }
  } finally {
    if (messageLoad === request) {
      messageLoad = undefined
      loadingMessages.value = false
    }
  }
}

async function selectSession(sessionId: string) {
  abortStream()
  flushBuffers()
  stopTypewriter()
  if (activeSessionId.value !== sessionId) messages.value = []
  activeSessionId.value = sessionId
  const session = sessions.value.find((item) => item.sessionId === sessionId)
  if (session) {
    mode.value = session.mode
    boundKbIds.value = [...(session.boundKbIds ?? [])]
    providerId.value = session.activeProviderId ?? ''
    model.value = session.activeModel ?? ''
  }
  streamBroken.value = false
  activeStream.value = null
  activeCitation.value = null
  taskRunId.value = ''
  taskEvents.value = []
  taskController?.abort()
  await loadMessages()
}

async function createSession(titleSeed?: string): Promise<ChatSession> {
  const title = (titleSeed || '新会话').slice(0, 60)
  const created = await http.post<ChatSession>('/api/v1/chat/sessions', {
    title,
    mode: mode.value,
    kbIds: boundKbIds.value
  })
  sessions.value = [created, ...sessions.value]
  await selectSession(created.sessionId)
  return created
}

async function patchSession(payload: Record<string, unknown>) {
  const session = activeSession.value
  if (!session) return
  try {
    const updated = await http.patch<ChatSession>(
      `/api/v1/chat/sessions/${encodeURIComponent(session.sessionId)}`,
      payload
    )
    const index = sessions.value.findIndex((item) => item.sessionId === updated.sessionId)
    if (index >= 0) {
      sessions.value[index] = updated
    } else {
      sessions.value = [updated, ...sessions.value]
    }
    feedback.push('ok', '会话设置已更新')
  } catch (err) {
    feedback.push('error', `更新会话设置失败：${describeError(err)}`)
    await loadSessions()
  }
}

function changeMode(next: 'QA' | 'AGENT') {
  if (mode.value === next) return
  mode.value = next
  if (activeSession.value) {
    void patchSession({ mode: next, kbIds: boundKbIds.value })
  }
}

function toggleKb(kbId: string) {
  boundKbIds.value = boundKbIds.value.includes(kbId)
    ? boundKbIds.value.filter((item) => item !== kbId)
    : [...boundKbIds.value, kbId]
  if (activeSession.value) {
    void patchSession({ kbIds: boundKbIds.value })
  }
}

function applyProvider() {
  if (!activeSession.value) {
    feedback.push('info', '请先创建或选择会话')
    return
  }
  void patchSession({
    providerId: providerId.value || undefined,
    model: model.value || undefined,
    kbIds: boundKbIds.value
  })
}

async function loadKbs() {
  try {
    const page = await http.get<CursorPage<KbBase>>('/api/v1/kb/bases?limit=100')
    kbs.value = page.items ?? []
  } catch (err) {
    feedback.push('error', `加载知识库失败：${describeError(err)}`)
  }
}

async function loadProviders() {
  try {
    const result = await http.get<{ items: ProviderConfigView[] }>('/api/v1/providers')
    providers.value = result.items ?? []
    if (!providerId.value && providers.value.length > 0) {
      providerId.value = providers.value[0].providerId
      model.value = providers.value[0].defaultModel
    }
  } catch (err) {
    feedback.push('error', `加载模型供应商失败：${describeError(err)}`)
  }
}

async function loadApprovals() {
  try {
    const page = await http.get<CursorPage<ApprovalTicket>>('/api/v1/auth/approvals?status=PENDING&limit=20')
    approvals.value = (page.items ?? []).filter((item) => item.status === 'PENDING')
  } catch (err) {
    feedback.push('error', `加载待审批失败：${describeError(err)}`)
  }
}

async function decideApproval(ticket: ApprovalTicket, decision: 'APPROVED' | 'REJECTED') {
  try {
    await http.post<ApprovalTicket>(
      `/api/v1/auth/approvals/${encodeURIComponent(ticket.approvalId)}/decision`,
      { decision, comment: decisionComment.value.trim() || undefined }
    )
    approvals.value = approvals.value.filter((item) => item.approvalId !== ticket.approvalId)
    decisionComment.value = ''
    feedback.push('ok', decision === 'APPROVED' ? '已同意该高风险操作' : '已拒绝该高风险操作')
  } catch (err) {
    feedback.push('error', `提交审批决定失败：${describeError(err)}`)
  }
}

function onProviderChange() {
  const provider = providers.value.find((item) => item.providerId === providerId.value)
  if (provider) {
    model.value = provider.defaultModel
  }
}

function onComposerEnter(event: KeyboardEvent) {
  if (event.isComposing) return
  event.preventDefault()
  void sendMessage()
}

async function sendMessage() {
  const draftAtSend = draft.value
  const content = draftAtSend.trim()
  if (!content || sending.value || canCancel.value) return
  const body: Record<string, unknown> = { content, mode: mode.value }
  if (boundKbIds.value.length > 0) body.kbIds = [...boundKbIds.value]
  if (providerId.value) body.providerId = providerId.value
  if (model.value) body.model = model.value
  sending.value = true
  try {
    let session = activeSession.value
    if (!session) {
      session = await createSession(content.slice(0, 30))
    }
    const accepted = await http.post<SendMessageResponse>(
      `/api/v1/chat/sessions/${encodeURIComponent(session.sessionId)}/messages`,
      body
    )

    if (disposed || activeSessionId.value !== session.sessionId) return
    messageLoad?.abort()
    if (draft.value === draftAtSend) draft.value = ''
    const localUser: ChatMessage = {
      messageId: `local-${Date.now()}`,
      role: 'USER',
      contentText: content,
      status: 'COMPLETED'
    }
    const placeholder: ChatMessage = {
      messageId: accepted.messageId,
      role: 'ASSISTANT',
      contentText: '',
      status: 'STREAMING',
      citations: []
    }
    messages.value = [...messages.value, localUser, placeholder]
    if (accepted.taskRunId) {
      taskRunId.value = accepted.taskRunId
      taskEvents.value = []
      void subscribeTaskEvents(accepted.taskRunId)
    }
    beginStream(
      accepted.messageId,
      accepted.streamUrl || `/api/v1/chat/streams/${encodeURIComponent(accepted.messageId)}`
    )
    await scrollToBottom()
  } catch (err) {
    feedback.push('error', `发送失败：${describeError(err)}`)
  } finally {
    sending.value = false
  }
}

async function subscribeTaskEvents(id: string) {
  taskController?.abort()
  const controller = new AbortController()
  taskController = controller
  taskEvents.value = []
  await subscribeSse(`/api/v1/tasks/runs/${encodeURIComponent(id)}/events`, {
    signal: controller.signal,
    onEvent: (event) => {
      taskEvents.value = [
        ...taskEvents.value,
        {
          seq: event.id ?? '',
          event: event.event,
          at: new Date().toISOString(),
          summary: summarizeEvent(event.event, event.data)
        }
      ]
      if (event.event === 'approval.required') {
        void loadApprovals()
      }
      if (event.event === 'task.terminal') {
        void loadMessages()
      }
    },
    onError: (err) => {
      if (controller.signal.aborted) return
      feedback.push('error', `任务事件流中断：${describeError(err)}`)
    }
  })
}

function showCitation(citation: CitationSnippet) {
  activeCitation.value = citation
}

function closeCitation() {
  activeCitation.value = null
}

onMounted(async () => {
  oceanMotion.value = !window.matchMedia('(prefers-reduced-motion: reduce)').matches
  if (oceanCanvas.value) {
    ocean = createPelagicOcean(oceanCanvas.value)
    oceanResize = new ResizeObserver(() => {
      ocean?.resize()
      ocean?.draw(oceanElapsed, 0, null)
    })
    oceanResize.observe(oceanCanvas.value)
  }
  document.addEventListener('visibilitychange', syncOceanPlayback)

  const { workspaceDraft, workspaceAutoSend, ...routeState } = window.history.state ?? {}
  const incomingDraft = typeof workspaceDraft === 'string' ? workspaceDraft.trim() : ''
  const autoSend = Boolean(workspaceAutoSend) && Boolean(incomingDraft)
  if (typeof workspaceDraft === 'string' || workspaceAutoSend !== undefined) {
    window.history.replaceState(routeState, '')
  }

  await Promise.all([loadKbs(), loadProviders(), loadApprovals()])
  await loadSessions()

  if (incomingDraft) {
    if (autoSend) {
      await createSession(incomingDraft)
      draft.value = incomingDraft
      await sendMessage()
    } else {
      draft.value = incomingDraft
    }
  }
  syncOceanPlayback()
})

onBeforeUnmount(() => {
  disposed = true
  cancelAnimationFrame(oceanRaf)
  oceanResize?.disconnect()
  composerAnim?.cancel()
  document.removeEventListener('visibilitychange', syncOceanPlayback)
  messageLoad?.abort()
  abortStream()
  taskController?.abort()
  stopTypewriter()
  if (scrollTimer !== null) {
    window.clearTimeout(scrollTimer)
    scrollTimer = null
  }
  buffers.clear()
})
</script>

<template>
  <div
    class="chat-page chat-immersive"
    :class="{ 'is-idle': isIdle, 'history-open': historyOpen }"
    @pointermove="onOceanPointerMove"
    @pointerleave="onOceanPointerLeave"
  >
    <canvas ref="oceanCanvas" class="ocean-bg" aria-hidden="true" />

    <!-- 顶部沉浸控制条 -->
    <header class="chat-bar">
      <div class="chat-bar-left">
        <button
          type="button"
          class="xz-btn history-toggle"
          :aria-expanded="historyOpen"
          @click="historyOpen = !historyOpen"
        >
          <span>历史会话</span>
          <span class="history-count">{{ sessions.length }}</span>
        </button>
        <div class="chat-bar-title">
          <h2>{{ activeSession?.title || 'AI 对话' }}</h2>
          <span class="chat-bar-sub">
            {{ mode === 'QA' ? '知识库问答 · 支持引用溯源' : 'Agent 任务 · 后台执行与高风险审批' }}
          </span>
        </div>
      </div>

      <div class="chat-bar-right">
        <button
          type="button"
          class="motion-pill"
          :aria-pressed="!oceanMotion"
          @click="toggleOceanMotion"
        >
          <span aria-hidden="true" />
          {{ oceanMotion ? '暂停动作' : '恢复动作' }}
        </button>
        <PrecisionSegmented
          :model-value="mode"
          :options="[{ value: 'QA', label: '知识库问答' }, { value: 'AGENT', label: 'Agent 任务' }]"
          label="对话模式"
          @update:model-value="changeMode"
        />
        <GlassRefresh type="button" class="xz-btn" :busy="loadingMessages" @click="loadMessages">
          {{ loadingMessages ? '刷新中…' : '刷新' }}
        </GlassRefresh>
        <GlassButton
          type="button"
          class="xz-btn primary new-chat-btn"
          @click="historyOpen = false; createSession()"
        >
          ＋ 新建会话
        </GlassButton>
      </div>
    </header>

    <div class="chat-layout" :class="{ 'with-citation': activeCitation }">
      <!-- 历史会话抽屉遮罩 -->
      <div v-if="historyOpen" class="drawer-scrim" @click="historyOpen = false" />

      <!-- 历史会话抽屉 -->
      <aside class="session-drawer" :aria-hidden="!historyOpen">
        <div class="drawer-head">
          <span>历史会话 ({{ sessions.length }})</span>
          <button type="button" class="xz-btn small ghost" @click="historyOpen = false">收起</button>
        </div>
        <div v-if="sessions.length === 0" class="xz-empty">暂无会话</div>
        <ul v-else class="session-list">
          <li
            v-for="session in sessions"
            :key="session.sessionId"
            class="session-item"
            :class="{ active: session.sessionId === activeSessionId }"
            tabindex="0"
            :aria-current="activeSessionId === session.sessionId"
            @click="pickSession(session.sessionId)"
            @keydown.enter.self.prevent="pickSession(session.sessionId)"
            @keydown.space.self.prevent="pickSession(session.sessionId)"
          >
            <div class="session-title">{{ session.title }}</div>
            <div class="session-meta">
              <span class="xz-pill" :class="session.mode === 'QA' ? 'info' : 'warn'">{{ session.mode }}</span>
              <span class="xz-mono">{{ formatDateTime(session.updatedAt) }}</span>
            </div>
          </li>
        </ul>
      </aside>

      <!-- 对话主区（全幅填充） -->
      <section class="chat-main">
        <div v-if="taskRunId" class="task-strip">
          <div class="task-strip-head">
            <span>后台任务</span>
            <router-link class="task-link" :to="`/tasks?runId=${taskRunId}`">
              {{ taskRunId }} →
            </router-link>
          </div>
          <ul v-if="taskEvents.length > 0" class="task-events">
            <li v-for="(item, index) in taskEvents.slice(-6)" :key="`${item.seq}-${index}`">
              <span class="xz-mono">{{ item.seq ? `#${item.seq}` : '#' }}</span>
              <span class="task-event-name">{{ item.event }}</span>
              <span class="task-event-summary">{{ item.summary }}</span>
            </li>
          </ul>
          <div v-else class="task-strip-empty">等待任务事件…</div>
        </div>

        <div ref="messageScroll" class="message-scroll">
          <!-- 高风险审批确认卡 -->
          <div v-if="approvals.length > 0" class="approval-stack">
            <article v-for="ticket in approvals" :key="ticket.approvalId" class="approval-card">
              <div class="approval-head">
                <span class="approval-title">⚠ 高风险操作待确认</span>
                <StatusPill :status="ticket.status" />
              </div>
              <div class="approval-grid">
                <span class="approval-label">动作类型</span>
                <span class="xz-mono">{{ ticket.actionType }}</span>
                <span class="approval-label">目标</span>
                <span class="xz-mono">{{ ticket.targetId === '*' ? '默认知识库' : ticket.targetId }}</span>
                <template v-if="ticket.taskRunId">
                  <span class="approval-label">任务</span>
                  <span class="xz-mono">
                    {{ ticket.taskRunId }}<template v-if="ticket.stepId"> · {{ ticket.stepId }}</template>
                  </span>
                </template>
                <span class="approval-label">影响</span>
                <span>{{ ticket.impactSummary || '未提供' }}</span>
                <span class="approval-label">参数指纹</span>
                <span class="xz-mono">{{ ticket.canonicalParamsHash }}</span>
                <span class="approval-label">过期时间</span>
                <span class="xz-mono">{{ formatDateTime(ticket.expiresAt) }}</span>
              </div>
              <div class="approval-actions">
                <input
                  v-model="decisionComment"
                  class="xz-input"
                  type="text"
                  maxlength="500"
                  placeholder="备注（可选，≤500 字）"
                />
                <GlassButton type="button" class="xz-btn primary" @click="decideApproval(ticket, 'APPROVED')">
                  同意并执行
                </GlassButton>
                <GlassButton type="button" class="xz-btn danger" @click="decideApproval(ticket, 'REJECTED')">
                  拒绝
                </GlassButton>
              </div>
            </article>
          </div>

          <!-- 空态：深海发光水母沉浸开场 -->
          <div v-if="isIdle" class="ocean-hero">
            <div class="ocean-eyebrow">✳ 一种更安静的工作方式</div>
            <h1 class="ocean-title">我们在探索什么？</h1>
          </div>

          <article
            v-for="message in messages"
            :key="message.messageId"
            class="message"
            :class="message.role === 'USER' ? 'from-user' : 'from-assistant'"
          >
            <div class="message-head">
              <span class="role-badge">{{ message.role === 'USER' ? '我' : message.role === 'ASSISTANT' ? 'AI' : '摘要' }}</span>
              <StatusPill :status="message.status" />
            </div>

            <div v-if="message.role === 'ASSISTANT'" class="message-body">
              <MarkdownPreview
                v-if="message.contentText"
                :markdown="message.contentText"
                :streaming="message.status === 'STREAMING'"
              />
              <span v-if="message.contentText && message.status === 'STREAMING'" class="stream-caret" />
              <GlassThinking v-if="!message.contentText && message.status === 'STREAMING' && !streamBroken" label="正在思考并生成回复" />
            </div>
            <div v-else class="message-body user-text">{{ message.contentText }}</div>

            <div v-if="message.citations && message.citations.length > 0" class="citation-chips">
              <span class="citation-label">引用出处</span>
              <GlassTooltip
                v-for="(citation, index) in message.citations"
                :key="`${citation.docId}-${citation.charStart}-${index}`"
                :content="`${citation.docId}${citation.headingPath ? ` · ${citation.headingPath}` : ''}${citation.excerpt ? `\n${citation.excerpt}` : ''}`"
              >
                <GlassButton
                  type="button"
                  class="citation-chip"
                  @click="showCitation(citation)"
                >
                  [{{ index + 1 }}] {{ shortRef(citation.docId) }}
                </GlassButton>
              </GlassTooltip>
            </div>

            <div v-if="message.memoryRefs && message.memoryRefs.length > 0" class="memory-refs">
              <span class="citation-label">长期记忆</span>
              <span
                v-for="ref in message.memoryRefs"
                :key="ref"
                class="memory-chip"
                :title="ref"
              >{{ shortRef(ref) }}</span>
            </div>
          </article>
        </div>

        <div v-if="streamBroken" class="retry-bar">
          <span class="retry-text">⚠ 流式连接已断开（已保留已收到内容）</span>
          <GlassButton type="button" class="xz-btn small primary" @click="retryStream">
            继续接收回复
          </GlassButton>
          <GlassButton type="button" class="xz-btn small" @click="refreshFailedMessage">重新加载消息</GlassButton>
        </div>

        <!-- 悬浮毛玻璃输入卡（空态居中，发消息后 FLIP 归位到底部） -->
        <div ref="composerEl" class="composer">
          <GlassThinking v-if="sending && !streamingMessage" label="正在提交" />
          <form class="composer-input" @submit.prevent="sendMessage">
            <textarea
              v-model="draft"
              class="xz-textarea"
              rows="2"
              aria-label="输入消息"
              :placeholder="mode === 'QA' ? '向知识库提问，回答会附带引用出处…' : '描述一个目标，交给后台 Agent 执行…'"
              @keydown.enter.exact="onComposerEnter"
            />
            <div class="composer-actions">
              <GlassButton v-if="canCancel" type="button" class="xz-btn danger small" @click="cancelGeneration">
                停止
              </GlassButton>
              <GlassSend :disabled="!draft.trim() || canCancel" :pending="sending" />
            </div>
          </form>

          <div class="composer-foot">
            <GlassAccordion class="composer-settings" label="知识库与模型">
              <div class="composer-tools">
                <div class="tool-field">
                  <span>知识库</span>
                  <span v-if="kbs.length === 0" class="tool-empty">暂无可绑定知识库</span>
                  <span v-else class="kb-checks">
                    <label v-for="kb in kbs" :key="kb.kbId" class="xz-check">
                      <input
                        type="checkbox"
                        :checked="boundKbIds.includes(kb.kbId)"
                        @change="toggleKb(kb.kbId)"
                      />
                      {{ kb.name }}
                    </label>
                  </span>
                </div>
              </div>
              <div class="composer-tools">
                <label class="tool-field">
                  <span>供应商</span>
                  <GlassSelect
                    v-model="providerId"
                    compact
                    aria-label="选择模型供应商"
                    :options="[
                      { value: '', label: '（使用会话默认）' },
                      ...providers.map((p) => ({ value: p.providerId, label: `${p.name}${p.isMock ? ' · Mock' : ''}` }))
                    ]"
                    @change="onProviderChange"
                  />
                </label>
                <label class="tool-field">
                  <span>模型</span>
                  <input v-model="model" class="xz-input compact" type="text" placeholder="default-model" />
                </label>
                <GlassButton type="button" class="xz-btn small" :disabled="!activeSession" @click="applyProvider">
                  应用到会话
                </GlassButton>
              </div>
            </GlassAccordion>
          </div>
        </div>

        <div v-if="isIdle" class="suggestion-row">
          <button
            v-for="item in suggestions"
            :key="item"
            type="button"
            class="suggestion-pill"
            @click="useSuggestion(item)"
          >
            {{ item }}
          </button>
        </div>

        <footer v-if="isIdle" class="ocean-hud-foot" aria-hidden="true">
          <div>远洋带 / ASCII<br />深度 0842 · 实时连接</div>
          <div class="hud-right">移动以扰动洋流<br />XiaoZhaiOS · AI 工作空间</div>
        </footer>
      </section>

      <!-- 引用出处侧栏 -->
      <aside v-if="activeCitation" class="xz-panel citation-panel">
        <div class="xz-panel-title">
          <span>引用出处</span>
          <GlassButton type="button" class="xz-btn ghost small" @click="closeCitation">收起</GlassButton>
        </div>
        <div class="citation-doc xz-mono">{{ activeCitation.docId }}</div>
        <div class="citation-meta xz-mono" :title="activeCitation.revisionId">
          修订 {{ shortRef(activeCitation.revisionId) }} · 字符 {{ activeCitation.charStart }}-{{ activeCitation.charEnd }}
        </div>
        <div v-if="activeCitation.headingPath" class="citation-heading">{{ activeCitation.headingPath }}</div>
        <blockquote class="citation-excerpt">
          <mark>{{ activeCitation.excerpt }}</mark>
        </blockquote>
        <p class="citation-tip">
          引用来自 kb_chunk + kb_revision；若源文档已删除，该引用会立即失效。
        </p>
      </aside>
    </div>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.chat-immersive {
  position: relative;
  isolation: isolate;
  display: flex;
  flex-direction: column;
  width: 100%;
  max-width: none !important;
  height: 100%;
  min-height: 0;
  padding: 18px clamp(16px, 2.4vw, 34px) 18px;
  gap: 12px;
  color: var(--ink);
  background: transparent;
  overflow: hidden;
  transition: background-color 360ms ease, color 260ms ease;
}

.ocean-bg {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  z-index: -2;
  opacity: 0;
  pointer-events: none;
  transition: opacity 550ms ease;
}

:root[data-xz-theme='dark'] .chat-immersive:not(.is-idle) .ocean-bg {
  opacity: 0.24;
}

.motion-pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 34px;
  padding: 0 12px;
  border-radius: 999px;
  border: 1px solid var(--border);
  background: var(--soft);
  color: var(--secondary);
  font-size: 12px;
  cursor: pointer;
  transition: border-color 150ms ease, color 150ms ease, background-color 150ms ease;
}

.motion-pill span {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #8bd9c6;
  box-shadow: 0 0 8px #8bd9c6;
}

.motion-pill[aria-pressed='true'] span {
  background: var(--faint);
  box-shadow: none;
}

.ocean-hud-foot {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  display: flex;
  justify-content: space-between;
  pointer-events: none;
  font: 10px/1.5 ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  letter-spacing: 0.12em;
  color: #698080;
}

.ocean-hud-foot .hud-right {
  text-align: right;
}

/* Deep Pelagic Idle State (ASCII Jellyfish Immersion) */
.chat-immersive.is-idle {
  background: #071115;
  color: #e7f1f2;
  --ink: #e7f1f2;
  --secondary: #bed4d6;
  --muted: #9cb6b9;
  --faint: #8fa9ad;
  --surface: rgba(20, 39, 43, 0.9);
  --soft: rgba(255, 255, 255, 0.05);
  --inset: #0b1d22;
  --line: rgba(166, 228, 227, 0.16);
  --border: rgba(166, 228, 227, 0.28);
  --accent: #9adbd6;
  --accent-hover: #bcece8;
  --accent-ink: #b6ebe5;
  --accent-on: #0e282d;
  --accent-soft: rgba(154, 219, 214, 0.11);
  --accent-line: rgba(154, 219, 214, 0.34);
  --solid: #14272b;
  --lens: linear-gradient(145deg, rgba(214, 248, 255, 0.16), rgba(145, 203, 220, 0.05));
  --lens-shadow: inset 0 1px 0 rgba(225, 249, 255, 0.24), 0 4px 18px rgba(0, 0, 0, 0.22);
  color-scheme: dark;
}

.chat-immersive.is-idle .ocean-bg {
  opacity: 1;
}

.chat-immersive.is-idle::after {
  content: '';
  position: absolute;
  inset: 0;
  z-index: -1;
  pointer-events: none;
  background: radial-gradient(ellipse at 50% 47%, rgba(6, 16, 21, 0.42) 0%, rgba(7, 16, 21, 0.04) 52%, rgba(2, 5, 7, 0.44) 100%);
}

/* Top Floating Bar */
.chat-bar {
  position: relative;
  z-index: 6;
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.chat-bar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.history-toggle {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  flex: none;
}

.history-count {
  display: inline-grid;
  place-items: center;
  min-width: 20px;
  height: 20px;
  padding: 0 5px;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent-ink);
  font-size: 11px;
  font-weight: 700;
}

.chat-bar-title {
  min-width: 0;
}

.chat-bar-title h2 {
  margin: 0;
  font-size: 17px;
  font-weight: 650;
  letter-spacing: -0.02em;
  color: var(--ink);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.chat-bar-sub {
  display: block;
  margin-top: 2px;
  font-size: 11px;
  color: var(--muted);
}

.chat-bar-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.new-chat-btn {
  white-space: nowrap;
}

/* Main Immersive Layout */
.chat-layout {
  position: relative;
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 0;
}

.chat-layout.with-citation {
  grid-template-columns: minmax(0, 1fr) 290px;
  gap: 14px;
}

/* Slide-over Session History Drawer */
.drawer-scrim {
  position: absolute;
  inset: 0;
  z-index: 8;
  background: rgba(8, 18, 26, 0.24);
  backdrop-filter: blur(2px);
  border-radius: 16px;
}

.session-drawer {
  position: absolute;
  inset: 0 auto 0 0;
  width: min(296px, 88%);
  z-index: 9;
  display: flex;
  flex-direction: column;
  padding: 14px;
  border-radius: 18px;
  border: 1px solid var(--border);
  background: var(--surface);
  box-shadow: 0 20px 56px rgba(8, 20, 32, 0.28), var(--glass-shadow);
  backdrop-filter: blur(26px) saturate(140%);
  opacity: 0;
  visibility: hidden;
  transform: translateX(-16px);
  pointer-events: none;
  transition: transform 240ms var(--ease, cubic-bezier(.2, .75, .25, 1)), opacity 200ms ease, visibility 240ms;
}

.chat-immersive.history-open .session-drawer {
  opacity: 1;
  visibility: visible;
  transform: none;
  pointer-events: auto;
}

.drawer-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
  font-size: 13px;
  font-weight: 650;
  color: var(--ink);
}

.session-list {
  list-style: none;
  margin: 0;
  padding: 0 2px 4px 0;
  display: flex;
  flex-direction: column;
  gap: 7px;
  overflow-y: auto;
}

.session-item {
  padding: 10px 11px;
  border: 1px solid var(--line);
  border-radius: 11px;
  background: var(--soft);
  cursor: pointer;
  transition: background-color 140ms ease, border-color 140ms ease, transform 140ms var(--ease);
}

@media (hover: hover) {
  .session-item:hover {
    border-color: var(--accent-line);
    background: var(--accent-soft);
    transform: translateY(-1px);
  }
}

.session-item.active {
  border-color: var(--accent-line);
  background: var(--accent-soft);
  box-shadow: inset 2px 0 0 var(--accent);
}

.session-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.session-meta {
  margin-top: 6px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.session-meta .xz-mono {
  font-size: 11px;
  color: var(--muted);
}

/* Full-bleed Chat Stream */
.chat-main {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  position: relative;
}

.chat-immersive.is-idle .chat-main {
  justify-content: center;
  align-items: center;
}

.task-strip {
  width: min(840px, 100%);
  align-self: center;
  margin-bottom: 8px;
  padding: 9px 12px;
  border: 1px solid var(--warn-line);
  background: var(--warn-bg);
  border-radius: 12px;
  font-size: 12px;
}

.task-strip-head {
  display: flex;
  justify-content: space-between;
  color: var(--warn);
  font-weight: 600;
}

.task-link {
  color: var(--accent-ink);
  text-decoration: none;
}

.task-link:hover {
  text-decoration: underline;
}

.task-events {
  list-style: none;
  margin: 6px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.task-events li {
  display: flex;
  gap: 8px;
  color: var(--secondary);
}

.task-event-name {
  font-weight: 600;
  color: var(--warn);
}

.task-event-summary {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.task-strip-empty {
  margin-top: 4px;
  color: var(--muted);
}

.message-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 18px max(4px, calc((100% - 840px) / 2)) 22px;
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.chat-immersive.is-idle .message-scroll {
  flex: 0 0 auto;
  width: 100%;
  padding: 0 0 26px;
  overflow: visible;
}

.ocean-hero {
  text-align: center;
  padding: 6px 12px;
}

.ocean-eyebrow {
  color: var(--accent-ink);
  letter-spacing: 0.24em;
  font: 600 11px/1.5 ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  margin-bottom: 14px;
}

.ocean-title {
  margin: 0;
  font-size: clamp(32px, 4.4vw, 56px);
  font-weight: 560;
  letter-spacing: -0.055em;
  line-height: 1.14;
  color: var(--ink);
}

.approval-stack {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.approval-card {
  border: 1px solid var(--danger-line);
  background: var(--danger-bg);
  border-radius: 14px;
  padding: 14px 16px;
}

.approval-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.approval-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--danger);
}

.approval-grid {
  display: grid;
  grid-template-columns: 74px minmax(0, 1fr);
  gap: 6px 10px;
  font-size: 12px;
  color: var(--ink);
}

.approval-label {
  color: var(--muted);
}

.approval-actions {
  margin-top: 10px;
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.approval-actions .xz-input {
  flex: 1;
  min-width: 160px;
}

@keyframes msg-in {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

/* Clean Immersive Messages */
.message {
  max-width: 100%;
  width: 100%;
  padding: 2px 6px;
  animation: msg-in 220ms var(--ease-out, cubic-bezier(.16, 1, .3, 1)) both;
}

.message.from-user {
  align-self: flex-end;
  width: auto;
  max-width: min(84%, 620px);
  padding: 12px 17px;
  border: 1px solid var(--accent-line);
  border-radius: 19px 19px 5px 19px;
  background: var(--accent-soft);
}

.message-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.role-badge {
  font-size: 12px;
  font-weight: 700;
  color: var(--secondary);
}

.message.from-assistant .role-badge::before {
  content: '✳';
  color: var(--accent-ink);
  margin-right: 7px;
}

.message-body {
  font-size: 14.5px;
  line-height: 1.8;
  color: var(--ink);
  word-break: break-word;
}

.user-text {
  white-space: pre-wrap;
}

.stream-caret {
  display: inline-block;
  width: 7px;
  height: 15px;
  margin-left: 3px;
  vertical-align: -2px;
  border-radius: 2px;
  background: var(--accent);
  animation: blink 0.9s steps(2, start) infinite;
}

@keyframes blink {
  to {
    visibility: hidden;
  }
}

.citation-chips {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px solid var(--line);
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.memory-refs {
  margin-top: 6px;
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.citation-label {
  font-size: 11px;
  color: var(--muted);
  margin-right: 2px;
}

.citation-chip {
  padding: 3px 10px;
  border-radius: 999px;
  border: 1px solid var(--accent-line);
  background: var(--accent-soft);
  color: var(--accent-ink);
  font-size: 11px;
  cursor: pointer;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  transition: background-color 140ms ease, border-color 140ms ease, transform 140ms var(--ease);
}

@media (hover: hover) {
  .citation-chip:hover {
    background: var(--accent);
    border-color: var(--accent);
    color: var(--accent-on);
    transform: translateY(-1px);
  }
}

.citation-chip:active {
  transform: scale(0.97);
}

.memory-chip {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--inset);
  color: var(--muted);
  font-size: 11px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}

.retry-bar {
  width: min(840px, 100%);
  align-self: center;
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 9px 12px;
  margin: 0 0 8px;
  border: 1px solid var(--danger-line);
  background: var(--danger-bg);
  border-radius: 12px;
  font-size: 12px;
  color: var(--danger);
}

.retry-text {
  flex: 1;
  min-width: 180px;
}

/* Floating Glass Composer Card */
.composer {
  width: min(840px, 100%);
  align-self: center;
  flex: none;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 13px 16px 11px;
  border: 1px solid var(--border);
  border-radius: 22px;
  background: var(--surface);
  box-shadow: var(--glass-shadow), 0 14px 40px -20px rgba(10, 26, 36, 0.25);
  backdrop-filter: blur(20px) saturate(140%);
  transition: border-color 180ms ease, box-shadow 180ms ease, background-color 260ms ease;
}

.composer:focus-within {
  border-color: var(--accent-line);
  box-shadow: var(--glass-shadow), 0 0 0 3px var(--accent-soft), 0 16px 44px -20px rgba(10, 26, 36, 0.3);
}

.chat-immersive.is-idle .composer {
  background: rgba(17, 31, 36, 0.88);
  border-color: rgba(156, 213, 213, 0.3);
  box-shadow: 0 18px 60px rgba(0, 0, 0, 0.42), inset 0 1px 0 rgba(255, 255, 255, 0.08);
}

.composer-input {
  display: flex;
  gap: 10px;
  align-items: flex-end;
}

.composer .xz-textarea {
  flex: 1;
  min-height: 54px;
  max-height: 160px;
  padding: 4px 2px;
  background: transparent !important;
  border: 0 !important;
  box-shadow: none !important;
  outline: none !important;
  resize: none;
  font-size: 15px;
  line-height: 1.65;
  color: var(--ink);
}

.chat-immersive.is-idle .composer .xz-textarea {
  min-height: 70px;
}

.composer-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.composer-foot {
  border-top: 1px solid var(--line);
  padding-top: 8px;
}

.composer-settings {
  color: var(--muted);
  width: 100%;
  font-size: 12px;
}

.composer-tools {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.composer-settings .composer-tools + .composer-tools {
  margin-top: 8px;
}

.tool-field {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11.5px;
  color: var(--muted);
}

.tool-empty {
  color: var(--faint);
}

.kb-checks {
  display: inline-flex;
  gap: 10px;
  flex-wrap: wrap;
}

.xz-select.compact,
.xz-input.compact {
  width: auto;
  min-width: 120px;
  max-width: 210px;
  min-height: 30px;
  padding: 4px 10px;
  font-size: 12px;
}

/* Idle Suggestion Pills */
.suggestion-row {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  padding-top: 16px;
  width: min(840px, 100%);
}

.suggestion-pill {
  padding: 6px 14px;
  border-radius: 999px;
  border: 1px solid rgba(179, 223, 223, 0.24);
  background: rgba(8, 25, 28, 0.72);
  color: #c8e0df;
  font-size: 12px;
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease, transform 140ms var(--ease);
}

@media (hover: hover) {
  .suggestion-pill:hover {
    background: rgba(20, 48, 52, 0.9);
    border-color: rgba(154, 219, 214, 0.55);
    color: #eef9f8;
    transform: translateY(-1px);
  }
}

.suggestion-pill:active {
  transform: scale(0.97);
}

/* Citation Drawer */
.citation-panel {
  min-height: 0;
  overflow-y: auto;
  border-radius: 18px;
  padding: 16px;
  animation: msg-in 220ms var(--ease-out, cubic-bezier(.16, 1, .3, 1)) both;
}

.citation-doc {
  font-size: 12px;
  color: var(--ink);
  font-weight: 600;
  word-break: break-all;
}

.citation-meta {
  margin-top: 4px;
  color: var(--muted);
}

.citation-heading {
  margin-top: 8px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--accent-ink);
}

.citation-excerpt {
  margin: 10px 0;
  padding: 10px 12px;
  border-left: 3px solid var(--accent);
  background: var(--inset);
  border-radius: 0 10px 10px 0;
  font-size: 12px;
  line-height: 1.7;
  color: var(--ink);
}

.citation-excerpt mark {
  background: var(--warn-bg);
  color: var(--warn);
  border-radius: 3px;
  padding: 0 3px;
}

.citation-tip {
  margin: 0;
  font-size: 11px;
  color: var(--muted);
  line-height: 1.6;
}

@media (max-width: 900px) {
  .chat-layout.with-citation {
    grid-template-columns: minmax(0, 1fr);
  }
  .citation-panel {
    position: absolute;
    inset: 0 0 0 auto;
    z-index: 9;
    width: min(310px, 94%);
  }
}

@media (prefers-reduced-motion: reduce) {
  .message,
  .citation-panel {
    animation: none;
  }
  .session-drawer,
  .ocean-bg {
    transition: none;
  }
  .session-item:hover,
  .citation-chip:hover,
  .suggestion-pill:hover {
    transform: none;
  }
}
</style>