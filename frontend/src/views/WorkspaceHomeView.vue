<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassAccordion from '@/components/xiaozhai-ui/GlassAccordion.vue'
import GlassSwitch from '@/components/xiaozhai-ui/GlassSwitch.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import PelagicPrompt from '@/components/xiaozhai-ui/PelagicPrompt.vue'
import PrecisionSegmented from '@/components/xiaozhai-ui/PrecisionSegmented.vue'
import MagneticBento from '@/components/xiaozhai-ui/MagneticBento.vue'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import { http } from '@/api/http'
import type { CursorPage, WorkspaceApp } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import { formatDateTime } from '@/components/biz/format'
import '@/components/biz/biz.css'

interface TodoItem {
  todoId: string
  title: string
  status: 'OPEN' | 'DONE'
  dueAt?: string | null
  createdAt?: string
}

interface AppListResponse {
  items: WorkspaceApp[]
}

interface RecentApp {
  appKey: string
  targetRefId?: string | null
  lastOpenedAt: string
}

interface NotificationItem {
  notificationId: string
  title: string
  summary: string
  isRead: boolean
  createdAt: string
  sourceType?: string | null
  sourceId?: string | null
  eventKey?: string | null
}

interface NotificationPage {
  items: NotificationItem[]
  unreadCount?: number
}

const NOTIFICATION_META: Record<string, { icon: string; tone: string; label: string }> = {
  SUCCEEDED: { icon: '✔', tone: 'ok', label: '成功' },
  PARTIAL: { icon: '◐', tone: 'warn', label: '部分成功' },
  FAILED: { icon: '✖', tone: 'danger', label: '失败' },
  CANCELLED: { icon: '⊘', tone: 'muted', label: '已取消' },
  WAITING_APPROVAL: { icon: '⏳', tone: 'warn', label: '待审批' },
  WAITING_CLARIFICATION: { icon: '？', tone: 'warn', label: '待补充' },
  PENDING_RECONCILE: { icon: '⚑', tone: 'warn', label: '待核对' }
}

const DEFAULT_NOTIFICATION_META = { icon: '•', tone: 'muted', label: '通知' }

function notificationMeta(item: NotificationItem) {
  return (item.eventKey && NOTIFICATION_META[item.eventKey]) || DEFAULT_NOTIFICATION_META
}

const authStore = useAuthStore()
const router = useRouter()
const feedback = useFeedback()

const apps = ref<WorkspaceApp[]>([])
const recentApps = ref<RecentApp[]>([])
const notifications = ref<NotificationItem[]>([])
const todos = ref<TodoItem[]>([])
const newTodoTitle = ref('')
const addingTodo = ref(false)
const updatingTodoIds = ref(new Set<string>())
const todoList = ref<HTMLElement>()
const serverUnreadCount = ref(0)
const notificationFilter = ref<'all' | 'unread'>('all')
const notificationFilters = [
  { value: 'all', label: '全部' },
  { value: 'unread', label: '未读' }
] as const
const markingAllRead = ref(false)
const loading = ref(false)
const togglingAppKey = ref('')

const today = ref(new Date())
const dateLabel = new Intl.DateTimeFormat('zh-CN', { weekday: 'short', month: 'long', day: 'numeric' })
const dayKey = new Intl.DateTimeFormat('en-CA', { year: 'numeric', month: '2-digit', day: '2-digit' })
const todayLabel = computed(() => dateLabel.format(today.value))

const completedTodoCount = computed(() => todos.value.filter((t) => t.status === 'DONE').length)
const todoPercent = computed(() =>
  todos.value.length === 0 ? 0 : Math.round((completedTodoCount.value / todos.value.length) * 100)
)
const todoGroups = computed(() => [
  { label: '待完成', items: todos.value.filter((item) => item.status === 'OPEN') },
  { label: '已完成', items: todos.value.filter((item) => item.status === 'DONE') }
].filter((group) => group.items.length))

const week = computed(() => {
  const current = today.value
  const weekday = (current.getDay() + 6) % 7
  const dueByDay = new Map<string, { total: number; done: number }>()
  for (const item of todos.value) {
    if (!item.dueAt) continue
    const key = dayKey.format(new Date(item.dueAt))
    const counts = dueByDay.get(key) ?? { total: 0, done: 0 }
    counts.total++
    if (item.status === 'DONE') counts.done++
    dueByDay.set(key, counts)
  }
  return ['一', '二', '三', '四', '五', '六', '日'].map((label, index) => {
    const date = new Date(current.getFullYear(), current.getMonth(), current.getDate() - weekday + index)
    const currentDay = index === weekday
    const counts = currentDay
      ? { total: todos.value.length, done: completedTodoCount.value }
      : dueByDay.get(dayKey.format(date)) ?? { total: 0, done: 0 }
    return { label, date: dateLabel.format(date), current: currentDay, ...counts }
  })
})

const unreadCount = computed(() => {
  const localUnread = notifications.value.filter((item) => !item.isRead).length
  return Math.max(serverUnreadCount.value, localUnread)
})

const visibleNotifications = computed(() =>
  notificationFilter.value === 'unread'
    ? notifications.value.filter((item) => !item.isRead)
    : notifications.value
)

const QUICK_LINK_CANDIDATES = [
  { appKey: 'chat', glyph: '✦', path: '/chat', label: 'AI 对话', desc: '提问、查资料或交办任务' },
  { appKey: 'kb', glyph: '▤', path: '/kb', label: '知识空间', desc: '查找资料，整理笔记' },
  { appKey: 'files', glyph: '▱', path: '/files', label: '文件空间', desc: '上传和整理文件' },
  { appKey: 'tasks', glyph: '✓', path: '/tasks', label: '智能体任务', desc: '管理待办，查看执行进度' },
  { appKey: 'approvals', glyph: '◇', path: '/approvals', label: '授权与审批', desc: '查看待确认的操作' },
  { appKey: 'music', glyph: '♫', path: '/music', label: '个人音乐', desc: '播放收藏的音乐' },
  { appKey: 'memory', glyph: '◎', path: '/memory', label: '长期记忆', desc: '让上下文持续生长' },
  { appKey: 'timer', glyph: '◷', path: '/timer', label: '番茄钟计时', desc: '专注计时与倒计时' },
  { appKey: 'calculator', glyph: '＝', path: '/calculator', label: '计算与换算', desc: '计算数值和换算单位' }
]

const quickLinks = computed(() => {
  const enabledMap = new Map(apps.value.map((a) => [a.appKey, a.enabled]))
  return QUICK_LINK_CANDIDATES.filter((link) => enabledMap.get(link.appKey) !== false)
})

const primaryLinks = computed(() =>
  ['tasks', 'kb', 'memory', 'files'].flatMap((key) => quickLinks.value.filter((link) => link.appKey === key))
)

const personalLinks = computed(() =>
  quickLinks.value.filter((link) => ['music', 'timer', 'calculator', 'approvals'].includes(link.appKey))
)

function updateEnabledApps() {
  const profile = authStore.user
  if (profile && apps.value.length) {
    authStore.updateProfile({
      ...profile,
      enabledApps: apps.value.filter((app) => app.enabled).map((app) => app.appKey)
    })
  }
}

async function loadTodos() {
  today.value = new Date()
  try {
    const page = await http.get<CursorPage<TodoItem>>('/api/v1/tasks/todos?limit=20')
    todos.value = page.items ?? []
  } catch {
    // 首页习惯卡静默容错，避免停用 tasks 时弹错
  }
}

async function toggleTodo(item: TodoItem, event: MouseEvent) {
  if (updatingTodoIds.value.has(item.todoId)) return
  updatingTodoIds.value.add(item.todoId)
  const nextStatus = item.status === 'DONE' ? 'OPEN' : 'DONE'
  const trigger = event.currentTarget
  try {
    const updated = await http.patch<TodoItem>(`/api/v1/tasks/todos/${encodeURIComponent(item.todoId)}`, {
      status: nextStatus
    })
    const restoreFocus = document.activeElement === trigger
    todos.value = todos.value.map((todo) => todo.todoId === updated.todoId ? updated : todo)
    if (restoreFocus) {
      await nextTick()
      todoList.value?.querySelector<HTMLButtonElement>(`[data-todo-id="${CSS.escape(item.todoId)}"]`)?.focus()
    }
  } catch (err) {
    feedback.push('error', `更新待办失败：${describeError(err)}`)
  } finally {
    updatingTodoIds.value.delete(item.todoId)
  }
}

async function addQuickTodo() {
  const title = newTodoTitle.value.trim()
  if (!title || addingTodo.value) return
  addingTodo.value = true
  try {
    const created = await http.post<TodoItem>('/api/v1/tasks/todos', { title })
    todos.value = [created, ...todos.value]
    newTodoTitle.value = ''
  } catch (err) {
    feedback.push('error', `新增待办失败：${describeError(err)}`)
  } finally {
    addingTodo.value = false
  }
}

async function loadOverview() {
  if (loading.value || togglingAppKey.value) return
  loading.value = true
  const results = await Promise.allSettled([
    http.get<AppListResponse>('/api/v1/workspace/apps'),
    http.get<CursorPage<RecentApp>>('/api/v1/workspace/recent'),
    loadTodos()
  ])

  const [appsResult, recentResult] = results

  if (appsResult.status === 'fulfilled') {
    apps.value = appsResult.value.items ?? []
    updateEnabledApps()
  } else {
    feedback.push('error', `加载应用列表失败：${describeError(appsResult.reason)}`)
  }

  if (recentResult.status === 'fulfilled') {
    recentApps.value = recentResult.value.items ?? []
  } else {
    feedback.push('error', `加载最近打开失败：${describeError(recentResult.reason)}`)
  }

  await loadNotifications()
  loading.value = false
}

async function loadNotifications() {
  try {
    const page = await http.get<NotificationPage>('/api/v1/tasks/notifications?limit=50')
    applyNotifications(page)
    return
  } catch {
    // 回退到 core 通用接口
  }
  try {
    const page = await http.get<NotificationPage>('/api/v1/workspace/notifications')
    applyNotifications(page)
  } catch (err) {
    feedback.push('error', `加载通知失败：${describeError(err)}`)
  }
}

function applyNotifications(page: NotificationPage) {
  notifications.value = page.items ?? []
  serverUnreadCount.value =
    typeof page.unreadCount === 'number'
      ? page.unreadCount
      : notifications.value.filter((item) => !item.isRead).length
}

async function toggleApp(app: WorkspaceApp) {
  togglingAppKey.value = app.appKey
  try {
    const updated = await http.patch<WorkspaceApp>(
      `/api/v1/workspace/apps/${encodeURIComponent(app.appKey)}`,
      { enabled: !app.enabled }
    )
    app.enabled = updated.enabled ?? !app.enabled
    updateEnabledApps()
    feedback.push('ok', `${app.displayName} 已${app.enabled ? '启用' : '停用'}`)
  } catch (err) {
    feedback.push('error', `切换应用状态失败：${describeError(err)}`)
  } finally {
    togglingAppKey.value = ''
  }
}

async function markRead(item: NotificationItem) {
  if (item.isRead) return
  try {
    await http.post(`/api/v1/workspace/notifications/${encodeURIComponent(item.notificationId)}/read`)
    item.isRead = true
    serverUnreadCount.value = Math.max(0, serverUnreadCount.value - 1)
    feedback.push('ok', '通知已标记为已读')
  } catch (err) {
    feedback.push('error', `标记已读失败：${describeError(err)}`)
  }
}

async function markAllRead() {
  if (unreadCount.value === 0 || markingAllRead.value) return
  markingAllRead.value = true
  try {
    await http.post<{ updated: number }>('/api/v1/tasks/notifications/read-all')
    notifications.value = notifications.value.map((item) => ({ ...item, isRead: true }))
    serverUnreadCount.value = 0
    feedback.push('ok', '全部通知已标记为已读')
  } catch (err) {
    feedback.push('error', `全部已读失败：${describeError(err)}`)
  } finally {
    markingAllRead.value = false
  }
}

function taskLink(item: NotificationItem): string | null {
  return item.sourceType === 'TASK' && item.sourceId
    ? `/tasks?runId=${encodeURIComponent(item.sourceId)}`
    : null
}

function openChat(draft: string, autoSend = false) {
  return router.push({
    name: 'chat',
    state: { workspaceDraft: draft, workspaceAutoSend: autoSend }
  })
}

onMounted(loadOverview)
</script>

<template>
  <div class="xz-page workspace-home">
    <!-- 顶部问候 + Precision 21 方形刷新旋钮 -->
    <header class="home-greeting">
      <div class="greeting-left">
        <h1>欢迎回来，{{ authStore.user?.username || '访客' }}。</h1>
        <p>在这里，整理思绪，连接知识，让灵感自然流动。</p>
      </div>
      <div class="greeting-right">
        <div class="overview-meta">
          <span class="overview-kicker">WORKSPACE OVERVIEW</span>
          <span class="overview-sub">玻璃工作台 · 实时数据</span>
        </div>
        <GlassRefresh square :busy="loading" status-text="刚刚刷新" @click="loadOverview">
          刷新概览
        </GlassRefresh>
      </div>
    </header>

    <!-- Bento Hero Row: 左侧深海水母 AI 对话 + 右侧今日习惯与待办 -->
    <section class="hero-bento">
      <PelagicPrompt
        class="home-prompt"
        :enabled="quickLinks.some((link) => link.appKey === 'chat')"
        @open="openChat"
      />

      <section class="habits-card" aria-labelledby="habits-title">
        <div class="habits-head">
          <div>
            <h2 id="habits-title">{{ todoPercent === 100 ? '全部完成' : '今日待办' }}</h2>
            <p class="habits-sub" aria-live="polite">{{ todayLabel }} · {{ completedTodoCount }}/{{ todos.length }} 已完成</p>
          </div>
          <RouterLink v-if="quickLinks.some((l) => l.appKey === 'tasks')" to="/tasks" class="habits-more" title="打开任务与 Agent">
            ↗
          </RouterLink>
        </div>

        <ul class="habits-week" aria-label="本周待办概览">
          <li v-for="day in week" :key="day.label" :aria-current="day.current ? 'date' : undefined"
              :title="`${day.date}：${day.total ? `${day.done}/${day.total} 已完成` : '无到期待办'}`">
            <span>{{ day.label }}</span>
            <span class="habits-day" :class="{ complete: day.total > 0 && day.done === day.total }"
                  :style="{ '--day-fill': day.total ? (100 * day.done / day.total) + '%' : '0%' }">
              <svg v-if="day.total && day.done === day.total" viewBox="0 0 24 24" aria-hidden="true">
                <path d="m5 12 4.5 4.5L19 7" />
              </svg>
              <span class="habits-sr">{{ day.date }}，{{ day.total ? `${day.done}/${day.total} 已完成` : '无到期待办' }}</span>
            </span>
          </li>
        </ul>

        <div v-if="todoGroups.length" ref="todoList" class="habits-list">
          <div v-for="group in todoGroups" :key="group.label" class="habits-group">
            <h3>{{ group.label }}（{{ group.items.length }}）</h3>
            <ul>
              <li v-for="item in group.items" :key="item.todoId" :class="{ done: item.status === 'DONE' }">
                <button type="button" class="habit-row" :aria-pressed="item.status === 'DONE'" :data-todo-id="item.todoId"
                        :aria-disabled="updatingTodoIds.has(item.todoId)" @click="toggleTodo(item, $event)">
                  <span class="habit-icon" aria-hidden="true">
                    <svg viewBox="0 0 24 24"><path d="M8 5H5v14h14V5h-3M8 3h8v4H8zM8 13l2 2 5-5" /></svg>
                  </span>
                  <span class="habit-title">
                    <span>{{ item.title }}</span>
                    <small v-if="item.dueAt">截止 {{ formatDateTime(item.dueAt) }}</small>
                  </span>
                  <span class="habit-dot" aria-hidden="true">
                    <svg v-if="item.status === 'DONE'" viewBox="0 0 24 24"><path d="m5 12 4.5 4.5L19 7" /></svg>
                  </span>
                </button>
              </li>
            </ul>
          </div>
        </div>
        <div v-else class="habits-empty">
          还没有待办事项，在下方写一条开启今天吧
        </div>

        <form class="habit-add" @submit.prevent="addQuickTodo">
          <input
            v-model="newTodoTitle"
            class="xz-input"
            type="text"
            maxlength="120"
            aria-label="添加今日待办"
            placeholder="＋ 添加今日待办，按 Enter 保存…"
          />
        </form>
      </section>
    </section>

    <!-- Bento Lower Row (1:1 glass-workspace): 快速入口 + 灵感收藏(3D文件夹) + 色彩灵感(流体轮播) -->
    <section class="lower-bento">
      <GlassPanel class="xz-panel quick-panel">
        <div class="xz-panel-title">
          <h2>快速入口</h2>
          <small>QUICK ACCESS</small>
        </div>
        <MagneticBento :links="primaryLinks" />
      </GlassPanel>

      <GlassPanel class="xz-panel folder-panel">
        <div class="xz-panel-title">
          <h2>灵感收藏</h2>
          <RouterLink to="/kb" class="habits-more" title="打开知识库与笔记">↗</RouterLink>
        </div>
        <iframe
          class="demo-frame"
          src="/xiaozhai-demos/stamp-folder.html"
          title="3D 邮票文件夹"
          loading="lazy"
        />
      </GlassPanel>

      <GlassPanel class="xz-panel flow-panel">
        <div class="xz-panel-title">
          <h2>色彩灵感</h2>
          <RouterLink to="/music" class="habits-more" title="打开个人音乐与工具">↗</RouterLink>
        </div>
        <iframe
          class="demo-frame"
          src="/xiaozhai-demos/flowing-colour-carousel.html"
          title="流体色彩拖尾轮播"
          loading="lazy"
        />
      </GlassPanel>
    </section>

    <!-- 通知中心 & 个人工具 -->
    <section class="aux-bento">
      <GlassPanel class="xz-panel notice-panel">
        <div class="xz-panel-title">
          <h2>
            通知中心
            <span v-if="unreadCount" class="unread-badge">{{ unreadCount }}</span>
          </h2>
          <div class="xz-row">
            <PrecisionSegmented
              v-model="notificationFilter"
              label="通知筛选"
              :options="notificationFilters"
            />
            <GlassButton
              type="button"
              class="xz-btn small"
              :disabled="markingAllRead || unreadCount === 0"
              @click="markAllRead"
            >
              全部已读
            </GlassButton>
          </div>
        </div>
        <div v-if="visibleNotifications.length === 0" class="xz-empty compact-empty">
          {{ notificationFilter === 'unread' ? '没有未读通知' : '暂无通知' }}
        </div>
        <ul v-else class="notification-list">
          <li v-for="item in visibleNotifications.slice(0, 4)" :key="item.notificationId" :class="{ unread: !item.isRead }">
            <span class="notification-icon" :class="`tone-${notificationMeta(item).tone}`" :title="notificationMeta(item).label">
              {{ notificationMeta(item).icon }}
            </span>
            <div class="notification-main">
              <div class="notification-title">
                <span>{{ item.title }}</span>
                <span v-if="!item.isRead" class="xz-pill warn">未读</span>
              </div>
              <div class="notification-summary">{{ item.summary }}</div>
              <div class="notification-foot">
                <span class="notification-time">{{ formatDateTime(item.createdAt) }}</span>
                <router-link v-if="taskLink(item)" class="notification-task-link" :to="taskLink(item) || '/tasks'">
                  查看任务 →
                </router-link>
              </div>
            </div>
            <GlassButton
              v-if="!item.isRead"
              type="button"
              class="xz-btn small"
              @click="markRead(item)"
            >
              已读
            </GlassButton>
          </li>
        </ul>
      </GlassPanel>

      <GlassPanel class="xz-panel tools-panel">
        <div class="xz-panel-title">
          <h2>个人工具与最近</h2>
          <small>TOOLS</small>
        </div>

        <div v-if="personalLinks.length" class="personal-links">
          <RouterLink v-for="link in personalLinks" :key="link.path" :to="link.path" class="personal-link">
            <span class="personal-glyph" aria-hidden="true">{{ link.glyph }}</span>
            <span class="personal-info">
              <strong>{{ link.label }}</strong>
              <small>{{ link.desc }}</small>
            </span>
          </RouterLink>
        </div>

        <div v-if="recentApps.length > 0" class="recent-strip">
          <span class="recent-heading">最近打开</span>
          <ul class="recent-list">
            <li v-for="(item, index) in recentApps.slice(0, 3)" :key="`${item.appKey}-${index}`">
              <span class="recent-name">{{ apps.find((app) => app.appKey === item.appKey)?.displayName || item.appKey }}</span>
              <span class="recent-time">{{ formatDateTime(item.lastOpenedAt) }}</span>
            </li>
          </ul>
        </div>
      </GlassPanel>
    </section>

    <!-- 折叠式应用开关管理 -->
    <GlassAccordion class="xz-panel app-settings" label="管理工作台应用">
      <div v-if="apps.length === 0" class="xz-empty">
        {{ loading ? '加载中…' : '暂无可管理的应用。' }}
      </div>
      <div v-else class="app-grid">
        <article v-for="app in apps" :key="app.appKey" class="app-card" :class="{ disabled: !app.enabled }">
          <div class="app-main">
            <div class="app-name">{{ app.displayName }}</div>
            <div class="xz-mono">{{ app.appKey }}</div>
          </div>
          <GlassSwitch
            :label="'启用' + app.displayName"
            :checked="app.enabled"
            :disabled="loading || Boolean(togglingAppKey)"
            @toggle="toggleApp(app)"
          />
        </article>
      </div>
    </GlassAccordion>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.workspace-home {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.home-greeting {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  padding: 0 2px;
}

.greeting-left h1 {
  margin: 0;
  font-size: clamp(24px, 2.8vw, 32px);
  font-weight: 600;
  letter-spacing: -0.04em;
  line-height: 1.16;
  color: var(--ink);
}

.greeting-left p {
  margin: 7px 0 0;
  font-size: 13px;
  color: var(--muted);
}

.greeting-right {
  display: flex;
  align-items: center;
  gap: 18px;
}

.overview-meta {
  text-align: right;
}

.overview-kicker {
  display: block;
  font: 600 10px/1.4 ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  letter-spacing: 0.16em;
  color: var(--muted);
}

.overview-sub {
  display: block;
  margin-top: 2px;
  font-size: 11.5px;
  color: var(--faint);
}

/* Bento Hero Row */
.hero-bento {
  display: grid;
  grid-template-columns: minmax(0, 1.85fr) minmax(272px, 0.92fr);
  gap: 15px;
  align-items: stretch;
}

.home-prompt {
  height: 332px;
  min-height: 332px;
}

/* Daily Habits / Todo Card */
.habits-card {
  color-scheme: light;
  --habits-green: #19965d;
  --habits-ink: #171817;
  --habits-muted: #656963;
  --habits-soft: #f1f1ef;
  --habits-line: #deded9;
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  height: 332px;
  padding: 19px;
  border: 1px solid #d9d9d5;
  border-radius: 22px;
  background: #fff;
  color: var(--habits-ink);
  box-shadow: 0 12px 29px #29292312, 0 2px 5px #24242005;
}

.habits-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.habits-head h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  color: var(--habits-ink);
}

.habits-sub {
  margin: 3px 0 0;
  font-size: 11.5px;
  color: var(--habits-muted);
}

.habits-more {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 9px;
  border: 1px solid var(--habits-line);
  background: var(--habits-soft);
  color: var(--habits-muted);
  text-decoration: none;
  font-size: 14px;
  transition: background-color 140ms ease, color 140ms ease;
}

.habits-more:hover {
  background: #e0f3e9;
  color: #166d47;
}

.habits-week {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 4px;
  padding: 0;
  margin: 2px 0;
  list-style: none;
}

.habits-week li {
  display: grid;
  justify-items: center;
  gap: 6px;
  min-width: 0;
  color: var(--habits-muted);
  font-size: 11px;
}

.habits-day {
  display: grid;
  place-items: center;
  width: min(34px, 100%);
  aspect-ratio: 1;
  border-radius: 50%;
  background: conic-gradient(var(--habits-green) var(--day-fill), var(--habits-soft) 0);
  color: #fff;
  font-size: 10px;
  font-weight: 650;
}

.habits-week li[aria-current='date'] {
  color: var(--habits-ink);
  font-weight: 700;
}

.habits-week li[aria-current='date'] .habits-day {
  outline: 1.5px solid var(--habits-ink);
  outline-offset: 3px;
}

.habits-day svg, .habit-row svg {
  width: 15px;
  height: 15px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2.4;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.habits-sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}

.habits-list {
  margin: 0;
  padding: 0;
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  border-top: 1px solid var(--habits-line);
}

.habits-group h3 {
  margin: 8px 5px 3px;
  color: var(--habits-muted);
  font-size: 11px;
  font-weight: 600;
}

.habits-group ul {
  list-style: none;
  margin: 0;
  padding: 2px 3px;
}

.habit-row {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 3px;
  border: 1px solid transparent;
  border-radius: 8px;
  background: transparent;
  color: var(--habits-ink);
  font-size: 12.5px;
  text-align: left;
  cursor: pointer;
  transition: background-color 140ms ease, border-color 140ms ease, transform 140ms ease;
}

.habit-row:focus-visible {
  outline: 2px solid var(--habits-green);
  outline-offset: -2px;
}

.habit-row:active { transform: scale(.98); }

.habit-row[aria-disabled='true'] { cursor: progress; }

@media (hover: hover) {
  .habit-row:hover {
    background: var(--habits-soft);
  }
}

.habit-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 34px;
  height: 34px;
  border-radius: 50%;
  background: var(--habits-soft);
}

.done .habit-icon {
  background: #e0f3e9;
  color: #238f60;
}

.habit-dot {
  flex: none;
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  margin-inline: 5px;
  border-radius: 50%;
  border: 1.5px solid #a2a7a0;
  background: #fff;
  color: #fff;
  font-size: 11px;
  font-weight: 700;
  transition: background-color 180ms ease, border-color 180ms ease;
}

.habits-list li.done .habit-dot {
  background: var(--habits-green);
  border-color: var(--habits-green);
}

.habits-list li.done .habit-title {
  color: var(--habits-muted);
}

@media (prefers-reduced-motion: reduce) {
  .habit-row, .habit-dot { transition: none; }
  .habit-row:active { transform: none; }
}

.habit-title {
  flex: 1;
  min-width: 0;
}

.habit-title span, .habit-title small {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.habit-title small {
  margin-top: 2px;
  color: var(--habits-muted);
  font-size: 11px;
}

.habits-empty {
  flex: 1;
  display: grid;
  place-items: center;
  text-align: center;
  padding: 18px 10px;
  font-size: 12px;
  color: var(--habits-muted);
}

.habit-add .xz-input {
  min-height: 34px;
  border-color: var(--habits-line);
  background: var(--habits-soft);
  color: var(--habits-ink);
  font-size: 12px;
}

.habit-add .xz-input::placeholder { color: var(--habits-muted); }
.habit-add .xz-input:focus-visible, .habits-more:focus-visible {
  outline: 2px solid var(--habits-green);
  outline-offset: 2px;
}

/* Lower 3-Column Bento */
.lower-bento {
  display: grid;
  grid-template-columns: minmax(0, 1.2fr) minmax(0, 0.85fr) minmax(0, 1.15fr);
  gap: 16px;
  align-items: stretch;
}

.folder-panel,
.flow-panel {
  display: flex;
  flex-direction: column;
}

.demo-frame {
  width: 100%;
  height: 202px;
  border: 0;
  border-radius: 13px;
  display: block;
  background: transparent;
}

.aux-bento {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.xz-panel-title h2 {
  margin: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 650;
  color: var(--ink);
}

.unread-badge {
  display: inline-grid;
  place-items: center;
  min-width: 20px;
  height: 20px;
  padding: 0 6px;
  border-radius: 999px;
  background: var(--warn-bg);
  border: 1px solid var(--warn-line);
  color: var(--warn);
  font-size: 11px;
  font-weight: 700;
}

.compact-empty {
  padding: 24px 10px;
}

.notification-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.notification-list li {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 10px 11px;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: var(--soft);
}

.notification-list li.unread {
  border-color: var(--accent-line);
  background: var(--accent-soft);
}

.notification-icon {
  flex: none;
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 8px;
  font-size: 12px;
  font-weight: 700;
  background: var(--inset);
  color: var(--secondary);
}

.notification-icon.tone-ok { background: var(--good-bg); color: var(--good); }
.notification-icon.tone-warn { background: var(--warn-bg); color: var(--warn); }
.notification-icon.tone-danger { background: var(--danger-bg); color: var(--danger); }

.notification-main {
  flex: 1;
  min-width: 0;
}

.notification-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink);
}

.notification-summary {
  margin-top: 3px;
  font-size: 11.5px;
  color: var(--secondary);
  line-height: 1.5;
}

.notification-foot {
  margin-top: 4px;
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 11px;
  color: var(--muted);
}

.notification-task-link {
  color: var(--accent-ink);
  text-decoration: none;
}

/* Personal Tools & Recent */
.personal-links {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.personal-link {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 11px;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: var(--soft);
  color: var(--ink);
  text-decoration: none;
  transition: background-color 150ms ease, border-color 150ms ease, transform 150ms ease;
}

@media (hover: hover) {
  .personal-link:hover {
    border-color: var(--accent-line);
    background: var(--accent-soft);
    transform: translateY(-1px);
  }
}

.personal-glyph {
  flex: none;
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border-radius: 9px;
  border: 1px solid var(--line);
  background: var(--lens);
  color: var(--accent-ink);
  font-size: 16px;
}

.personal-info {
  min-width: 0;
}

.personal-info strong {
  display: block;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink);
}

.personal-info small {
  display: block;
  margin-top: 1px;
  font-size: 10.5px;
  color: var(--muted);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.recent-strip {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
}

.recent-heading {
  display: block;
  margin-bottom: 7px;
  font-size: 11px;
  font-weight: 600;
  color: var(--muted);
}

.recent-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.recent-list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 6px 9px;
  border-radius: 8px;
  background: var(--inset);
  font-size: 11.5px;
}

.recent-name {
  font-weight: 550;
  color: var(--ink);
}

.recent-time {
  color: var(--muted);
  font-size: 10.5px;
}

/* App Management Accordion */
.app-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(100%, 200px), 1fr));
  gap: 10px;
}

.app-card {
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 11px 13px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  background: var(--soft);
}

.app-card.disabled {
  opacity: 0.6;
}

.app-name {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink);
}

@media (max-width: 1150px) {
  .hero-bento,
  .lower-bento,
  .aux-bento {
    grid-template-columns: 1fr;
  }
}
</style>
