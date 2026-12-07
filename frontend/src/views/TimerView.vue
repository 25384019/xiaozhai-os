<script setup lang="ts">
import PrecisionSegmented from '@/components/xiaozhai-ui/PrecisionSegmented.vue'
import GlassRing from '@/components/xiaozhai-ui/GlassRing.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { http } from '@/api/http'
import type { TimerSession } from '@/api/types'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import StatusPill from '@/components/biz/StatusPill.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import { formatDuration } from '@/components/biz/format'
import '@/components/biz/biz.css'

const feedback = useFeedback()

const STORAGE_KEY = 'xiaozhaios_timer_id'

/* --------------------------- 本地秒表 --------------------------- */
const stopwatchElapsed = ref(0)
const stopwatchRunning = ref(false)
let stopwatchTimer: number | null = null
let stopwatchStartedAt = 0

function startStopwatch() {
  if (stopwatchRunning.value) return
  stopwatchRunning.value = true
  stopwatchStartedAt = Date.now() - stopwatchElapsed.value
  stopwatchTimer = window.setInterval(() => {
    stopwatchElapsed.value = Date.now() - stopwatchStartedAt
  }, 50)
}

function pauseStopwatch() {
  stopwatchRunning.value = false
  if (stopwatchTimer !== null) {
    window.clearInterval(stopwatchTimer)
    stopwatchTimer = null
  }
}

function resetStopwatch() {
  pauseStopwatch()
  stopwatchElapsed.value = 0
}

const stopwatchText = computed(() => formatDuration(stopwatchElapsed.value / 1000))
const stopwatchMillis = computed(() => String(Math.floor((stopwatchElapsed.value % 1000) / 10)).padStart(2, '0'))

/* --------------------------- 本地倒计时 --------------------------- */
const countdownMinutes = ref(5)
const countdownRemaining = ref(300)
const countdownTotal = ref(300)
const countdownRunning = ref(false)
let countdownTimer: number | null = null
let countdownEndAt = 0

function startCountdown() {
  if (countdownRunning.value) return
  if (countdownRemaining.value <= 0) {
    countdownTotal.value = Math.max(1, Math.round(countdownMinutes.value * 60))
    countdownRemaining.value = countdownTotal.value
  }
  countdownRunning.value = true
  countdownEndAt = Date.now() + countdownRemaining.value * 1000
  countdownTimer = window.setInterval(() => {
    const remaining = Math.max(0, Math.round((countdownEndAt - Date.now()) / 1000))
    countdownRemaining.value = remaining
    if (remaining <= 0) {
      pauseCountdown()
      feedback.push('info', '本地倒计时结束')
    }
  }, 200)
}

function pauseCountdown() {
  countdownRunning.value = false
  if (countdownTimer !== null) {
    window.clearInterval(countdownTimer)
    countdownTimer = null
  }
}

function resetCountdown() {
  pauseCountdown()
  countdownTotal.value = Math.max(1, Math.round(countdownMinutes.value * 60))
  countdownRemaining.value = countdownTotal.value
}

const countdownText = computed(() => formatDuration(countdownRemaining.value))

/* ------------------------ 持久化番茄钟（服务端） ------------------------ */
const timerMode = ref<'POMODORO' | 'COUNTDOWN'>('POMODORO')
const timerMinutes = ref(25)
const persistentTimer = ref<TimerSession | null>(null)
const timerDisplay = ref('--:--')
const timerBusy = ref('')
const timerLoading = ref(false)
let tickTimer: number | null = null

function computeRemaining(timer: TimerSession): number {
  if (timer.status === 'RUNNING' && timer.endAtUtc) {
    const endAt = Date.parse(timer.endAtUtc)
    if (!Number.isNaN(endAt)) {
      return Math.max(0, Math.round((endAt - Date.now()) / 1000))
    }
  }
  if (typeof timer.remainingSec === 'number') {
    return Math.max(0, timer.remainingSec)
  }
  return 0
}

function updateTimerDisplay() {
  if (!persistentTimer.value) {
    timerDisplay.value = '--:--'
    return
  }
  timerDisplay.value = formatDuration(computeRemaining(persistentTimer.value))
}

function startTicking() {
  if (tickTimer !== null) return
  tickTimer = window.setInterval(() => {
    updateTimerDisplay()
  }, 250)
}

function stopTicking() {
  if (tickTimer !== null) {
    window.clearInterval(tickTimer)
    tickTimer = null
  }
}

function applyTimer(timer: TimerSession) {
  persistentTimer.value = timer
  updateTimerDisplay()
  if (timer.status === 'RUNNING') {
    startTicking()
  } else {
    stopTicking()
  }
  try {
    localStorage.setItem(STORAGE_KEY, timer.timerId)
  } catch {
    // 本地存储不可用时忽略
  }
}

async function createPersistentTimer() {
  const minutes = Number(timerMinutes.value)
  if (!Number.isFinite(minutes) || minutes <= 0) {
    feedback.push('info', '请输入大于 0 的分钟数')
    return
  }
  timerBusy.value = 'create'
  try {
    const created = await http.post<TimerSession>('/api/v1/tools/timers', {
      mode: timerMode.value,
      durationSec: Math.round(minutes * 60)
    })
    applyTimer({
      timerId: created.timerId,
      status: created.status || 'RUNNING',
      endAtUtc: created.endAtUtc,
      remainingSec: created.remainingSec ?? Math.round(minutes * 60)
    })
    feedback.push('ok', '持久计时已创建（使用 endAtUtc 校准）')
  } catch (err) {
    feedback.push('error', `创建计时失败：${describeError(err)}`)
  } finally {
    timerBusy.value = ''
  }
}

async function patchPersistentTimer(action: 'PAUSE' | 'RESUME' | 'CANCEL') {
  const timer = persistentTimer.value
  if (!timer) return
  timerBusy.value = action
  try {
    const updated = await http.patch<TimerSession>(
      `/api/v1/tools/timers/${encodeURIComponent(timer.timerId)}`,
      { action }
    )
    applyTimer({
      timerId: updated.timerId || timer.timerId,
      status: updated.status,
      endAtUtc: updated.endAtUtc ?? null,
      remainingSec: updated.remainingSec ?? timer.remainingSec
    })
    feedback.push('ok', `计时状态已更新：${updated.status}`)
  } catch (err) {
    feedback.push('error', `更新计时失败：${describeError(err)}`)
  } finally {
    timerBusy.value = ''
  }
}

async function refreshPersistentTimer() {
  const timer = persistentTimer.value
  if (!timer) {
    feedback.push('info', '还没有计时会话')
    return
  }
  timerLoading.value = true
  try {
    const snapshot = await http.get<TimerSession>(
      `/api/v1/tools/timers/${encodeURIComponent(timer.timerId)}`
    )
    applyTimer(snapshot)
    feedback.push('ok', '已按服务端快照校准')
  } catch (err) {
    feedback.push('error', `读取计时快照失败：${describeError(err)}`)
  } finally {
    timerLoading.value = false
  }
}

async function restoreTimerFromStorage() {
  let stored = ''
  try {
    stored = localStorage.getItem(STORAGE_KEY) ?? ''
  } catch {
    stored = ''
  }
  if (!stored) return
  timerLoading.value = true
  try {
    const snapshot = await http.get<TimerSession>(
      `/api/v1/tools/timers/${encodeURIComponent(stored)}`
    )
    applyTimer(snapshot)
  } catch {
    try {
      localStorage.removeItem(STORAGE_KEY)
    } catch {
      // 忽略
    }
  } finally {
    timerLoading.value = false
  }
}

onMounted(restoreTimerFromStorage)

onBeforeUnmount(() => {
  pauseStopwatch()
  pauseCountdown()
  stopTicking()
})
</script>

<template>
  <div class="xz-page">
    <PageHeader title="番茄钟" />

    <div class="timer-grid">
      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>本地秒表</span>
          <small>当前页面</small>
        </div>
        <div class="big-clock">
          {{ stopwatchText }}<span class="millis">.{{ stopwatchMillis }}</span>
        </div>
        <div class="xz-row">
          <GlassButton
            type="button"
            class="xz-btn primary"
            :disabled="stopwatchRunning"
            @click="startStopwatch"
          >
            开始
          </GlassButton>
          <GlassButton type="button" class="xz-btn" :disabled="!stopwatchRunning" @click="pauseStopwatch">
            暂停
          </GlassButton>
          <GlassButton type="button" class="xz-btn" @click="resetStopwatch">重置</GlassButton>
        </div>
      </GlassPanel>

      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>本地倒计时</span>
          <small>当前页面</small>
        </div>
        <GlassRing label="本地倒计时" :fraction="countdownRemaining / countdownTotal">{{ countdownText }}</GlassRing>
        <div class="xz-row">
          <label class="xz-label inline-label">
            <span>分钟</span>
            <input
              v-model.number="countdownMinutes"
              class="xz-input small-input"
              type="number"
              min="1"
              max="1440"
              :disabled="countdownRunning"
              @change="resetCountdown"
            />
          </label>
          <GlassButton
            type="button"
            class="xz-btn primary"
            :disabled="countdownRunning"
            @click="startCountdown"
          >
            开始
          </GlassButton>
          <GlassButton type="button" class="xz-btn" :disabled="!countdownRunning" @click="pauseCountdown">
            暂停
          </GlassButton>
          <GlassButton type="button" class="xz-btn" @click="resetCountdown">重置</GlassButton>
        </div>
      </GlassPanel>
    </div>

    <GlassPanel class="xz-panel">
      <div class="xz-panel-title">
        <span>持久番茄钟 / 倒计时</span>

      </div>

      <div class="create-row">
        <PrecisionSegmented
          v-model="timerMode" label="计时模式" :disabled="Boolean(persistentTimer)"
          :options="[{ value: 'POMODORO', label: '番茄钟' }, { value: 'COUNTDOWN', label: '倒计时' }]"
        />
        <label class="xz-label inline-label">
          <span>时长（分钟）</span>
          <input
            v-model.number="timerMinutes"
            class="xz-input small-input"
            type="number"
            min="1"
            max="1440"
            :disabled="Boolean(persistentTimer)"
          />
        </label>
        <GlassButton
          type="button"
          class="xz-btn primary"
          :disabled="timerBusy === 'create' || Boolean(persistentTimer)"
          @click="createPersistentTimer"
        >
          {{ timerBusy === 'create' ? '创建中…' : '开始持久计时' }}
        </GlassButton>
        <GlassButton type="button" class="xz-btn" :disabled="timerLoading" @click="refreshPersistentTimer">
          {{ timerLoading ? '校准中…' : '按服务端校准' }}
        </GlassButton>
      </div>

      <div v-if="!persistentTimer" class="xz-empty">还没有持久计时会话</div>

      <div v-else class="persistent-box">
        <div class="persistent-head">
          <span class="xz-mono">{{ persistentTimer.timerId }}</span>
          <StatusPill :status="persistentTimer.status" />
        </div>
        <div class="persistent-display">{{ timerDisplay }}</div>
        <div class="persistent-meta">
          <span v-if="persistentTimer.endAtUtc">endAtUtc：{{ persistentTimer.endAtUtc }}</span>
          <span v-else>暂停中，保留剩余秒数</span>
        </div>
        <div class="xz-row">
          <GlassButton
            type="button"
            class="xz-btn"
            :disabled="timerBusy === 'PAUSE'"
            @click="patchPersistentTimer('PAUSE')"
          >
            暂停
          </GlassButton>
          <GlassButton
            type="button"
            class="xz-btn primary"
            :disabled="timerBusy === 'RESUME'"
            @click="patchPersistentTimer('RESUME')"
          >
            继续
          </GlassButton>
          <GlassButton
            type="button"
            class="xz-btn danger"
            :disabled="timerBusy === 'CANCEL'"
            @click="patchPersistentTimer('CANCEL')"
          >
            取消
          </GlassButton>
        </div>
        <p class="persistent-tip">
          计时以服务端 <span class="xz-mono">endAtUtc</span> 为准：本地只做倒计时展示，暂停/继续都会重新校准，
          即使关闭页面或换设备也能恢复剩余时间。
        </p>
      </div>
    </GlassPanel>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.timer-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.big-clock {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 44px;
  font-weight: 700;
  color: #f0f3ff;
  font-variant-numeric: tabular-nums;
  margin: 6px 0 14px;
}

.millis {
  font-size: 20px;
  color: #b8c5e3;
}

.inline-label {
  flex-direction: row;
  align-items: center;
  gap: 8px;
}

.small-input {
  width: 96px;
  padding: 5px 8px;
  font-size: 12px;
}

.create-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.persistent-box {
  border: 1px solid #adc4ff68;
  background: #273a58;
  border-radius: 9px;
  padding: 14px;
}

.persistent-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.persistent-display {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 40px;
  font-weight: 700;
  color: #c7d6ff;
  font-variant-numeric: tabular-nums;
  margin: 8px 0;
}

.persistent-meta {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 11px;
  color: #b8c5e3;
  margin-bottom: 12px;
}

.persistent-tip {
  margin: 12px 0 0;
  font-size: 11px;
  color: #afbdd9;
  line-height: 1.7;
}
</style>
