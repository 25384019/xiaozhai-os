<script setup lang="ts">
// 1:1 Port of XiaoZhai UI v0.4.0 / components/ascii-jellyfish-prompt.html
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { createPelagicOcean } from './pelagicOcean'

defineProps<{ enabled: boolean }>()
const emit = defineEmits<{ open: [draft: string, autoSend?: boolean] }>()

const draft = ref('')
const focused = ref(false)
const startingPoints = ['总结知识库里的核心笔记', '整理今日待办与学习计划', '起草本周项目进展周报']
const typedPlaceholder = ref(startingPoints[0])
const canvas = ref<HTMLCanvasElement>()
const motion = ref(false)

let ocean: ReturnType<typeof createPelagicOcean>
let observer: ResizeObserver | undefined
let intersection: IntersectionObserver | undefined
let inView = false
let preference: MediaQueryList | undefined
let pointer: { x: number; y: number } | null = null
let frameId = 0
let elapsed = 0
let lastTime = 0

let wordIdx = 0
let charIdx = startingPoints[0].length
let deleting = true
let typeTimer: number | null = null

function clearTypeTimer() {
  if (typeTimer !== null) {
    window.clearTimeout(typeTimer)
    typeTimer = null
  }
}

function scheduleType() {
  clearTypeTimer()
  if (!motion.value || document.hidden || draft.value || focused.value) return
  const word = startingPoints[wordIdx]
  charIdx += deleting ? -1 : 1
  typedPlaceholder.value = word.slice(0, Math.max(0, charIdx))
  let delay = deleting ? 36 : 68
  if (!deleting && charIdx >= word.length) {
    deleting = true
    delay = 2000
  } else if (deleting && charIdx <= 0) {
    wordIdx = (wordIdx + 1) % startingPoints.length
    deleting = false
    delay = 320
  }
  typeTimer = window.setTimeout(scheduleType, delay)
}

function resetTypewriter() {
  clearTypeTimer()
  if (!draft.value && !focused.value) {
    typedPlaceholder.value = startingPoints[wordIdx]
    charIdx = startingPoints[wordIdx].length
    deleting = true
    if (motion.value) {
      typeTimer = window.setTimeout(scheduleType, 1600)
    }
  }
}

function step(timestamp: number) {
  const dt = lastTime ? Math.min(0.05, (timestamp - lastTime) / 1000) : 0
  lastTime = timestamp
  elapsed += dt
  ocean?.draw(elapsed, dt, pointer)
  frameId = requestAnimationFrame(step)
}

function updatePlayback() {
  cancelAnimationFrame(frameId)
  frameId = 0
  lastTime = 0
  if (ocean && motion.value && inView && !document.hidden) {
    frameId = requestAnimationFrame(step)
  }
  if (motion.value && inView && !document.hidden) {
    resetTypewriter()
  } else {
    clearTypeTimer()
  }
}

function syncPreference() {
  motion.value = !preference?.matches
  updatePlayback()
}

function toggleMotion() {
  motion.value = !motion.value
  updatePlayback()
}

function movePointer(event: PointerEvent) {
  if (!motion.value || event.pointerType === 'touch') return
  const target = event.currentTarget as HTMLElement
  const bounds = target.getBoundingClientRect()
  pointer = { x: event.clientX - bounds.left, y: event.clientY - bounds.top }
}

function submitPrompt() {
  const text = draft.value.trim()
  if (!text) return
  emit('open', text, true)
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    submitPrompt()
  }
}

function pickChip(text: string) {
  draft.value = text
  emit('open', text, true)
}

onMounted(() => {
  if (!canvas.value) return
  ocean = createPelagicOcean(canvas.value)
  if (!ocean) return
  preference = window.matchMedia('(prefers-reduced-motion: reduce)')
  preference.addEventListener('change', syncPreference)
  document.addEventListener('visibilitychange', updatePlayback)
  observer = new ResizeObserver(() => {
    ocean?.resize()
    ocean?.draw(elapsed, 0, null)
  })
  observer.observe(canvas.value)
  intersection = new IntersectionObserver(([entry]) => {
    inView = entry.isIntersecting
    updatePlayback()
  })
  intersection.observe(canvas.value)
  syncPreference()
})

onBeforeUnmount(() => {
  cancelAnimationFrame(frameId)
  clearTypeTimer()
  observer?.disconnect()
  intersection?.disconnect()
  preference?.removeEventListener('change', syncPreference)
  document.removeEventListener('visibilitychange', updatePlayback)
})
</script>

<template>
  <section
    class="pelagic"
    aria-labelledby="pelagic-title"
    @pointermove="movePointer"
    @pointerleave="pointer = null"
  >
    <canvas ref="canvas" class="ocean" aria-hidden="true" />

    <header class="pelagic-top">
      <div class="pelagic-brand">
        <svg viewBox="0 0 28 28" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
          <path d="M3 15C3 4 25 4 25 15C19 19 9 19 3 15Z" />
          <path d="M8 17q-4 5 0 9m5-8q-2 5 1 9m4-9q4 5 1 8M14 5v-3M5 6l-2-2m20 2 2-2" />
        </svg>
        <span>远洋性</span>
        <span class="hud">/ 01</span>
      </div>
      <button type="button" class="motion-btn" :aria-pressed="!motion" @click="toggleMotion">
        <span aria-hidden="true" />
        {{ motion ? '暂停动作' : '恢复动作' }}
      </button>
    </header>

    <div class="content">
      <div class="eyebrow">一种更安静的工作方式</div>
      <h2 id="pelagic-title">我们在探索什么？</h2>

      <form v-if="enabled" class="prompt" :class="{ 'has-text': Boolean(draft) }" @submit.prevent="submitPrompt">
        <textarea
          v-model="draft"
          rows="2"
          aria-label="向 AI 提问"
          placeholder="输入问题，按 Enter 立即开始对话…"
          @focus="focused = true; clearTypeTimer()"
          @blur="focused = false; resetTypewriter()"
          @keydown="onKeydown"
        />
        <div v-if="!draft" class="typed-placeholder" aria-hidden="true">
          {{ focused ? '输入问题，按 Enter 立即开始对话…' : typedPlaceholder }}
        </div>
        <div class="prompt-bar">
          <div class="context">
            <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
              <circle cx="10" cy="10" r="7" />
              <path d="M10 6v8M6 10h8" />
            </svg>
            <span>个人工作区 · 直达 AI 对话</span>
          </div>
          <button
            type="submit"
            class="send-btn"
            :disabled="!draft.trim()"
            aria-label="发送并进入 AI 对话"
            title="发送并进入 AI 对话"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M12 19V5m-6 6 6-6 6 6" />
            </svg>
          </button>
        </div>
      </form>
      <p v-else class="disabled-tip">AI 对话已停用，可在下方应用列表中重新启用。</p>

      <div v-if="enabled" class="starting-points">
        <button
          v-for="point in startingPoints"
          :key="point"
          type="button"
          class="chip"
          @click="pickChip(point)"
        >
          {{ point }}
        </button>
      </div>
    </div>

    <footer class="pelagic-foot" aria-hidden="true">
      <div class="hud">远洋带 / ASCII<br />深度 0842 · 实时连接</div>
      <div class="hud foot-right">移动以扰动洋流<br />XiaoZhaiOS · AI 工作台</div>
    </footer>
  </section>
</template>

<style scoped>
.pelagic {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  isolation: isolate;
  overflow: hidden;
  min-height: 332px;
  padding: 16px 22px 14px;
  border: 1px solid rgba(154, 219, 214, 0.24);
  border-radius: 22px;
  background: #05090b;
  color: #e7eeed;
  box-shadow: 0 20px 48px -20px rgba(3, 12, 16, 0.55);
}

.pelagic::before {
  content: '';
  position: absolute;
  inset: 0;
  z-index: 1;
  pointer-events: none;
  background: radial-gradient(ellipse at 50% 46%, rgba(7, 16, 18, 0) 0%, rgba(5, 9, 11, 0.36) 56%, rgba(3, 6, 7, 0.68) 100%);
}

.ocean {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  pointer-events: none;
  z-index: 0;
}

.pelagic-top,
.content,
.pelagic-foot {
  position: relative;
  z-index: 2;
}

.pelagic-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.pelagic-brand {
  display: flex;
  align-items: center;
  gap: 9px;
  font-weight: 650;
  font-size: 13.5px;
  letter-spacing: -0.02em;
  color: #e7eeed;
}

.pelagic-brand svg {
  width: 24px;
  height: 24px;
  color: #9be8e1;
}

.hud {
  font: 10px/1.5 ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  letter-spacing: 0.12em;
  color: #698080;
}

.motion-btn {
  display: inline-flex;
  gap: 8px;
  align-items: center;
  background: rgba(12, 23, 24, 0.72);
  border: 1px solid #263939;
  border-radius: 999px;
  padding: 6px 12px;
  font-size: 12px;
  color: #a8bfbd;
  cursor: pointer;
  transition: border-color 150ms ease, color 150ms ease;
}

.motion-btn:hover {
  border-color: #4b7070;
  color: #e4f3f1;
}

.motion-btn span {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #8bd9c6;
  box-shadow: 0 0 9px #8bd9c6;
}

.motion-btn[aria-pressed='true'] span {
  background: #6c7b7a;
  box-shadow: none;
}

.content {
  width: min(640px, 100%);
  margin: 8px auto;
  text-align: center;
}

.eyebrow {
  font: 10px ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  letter-spacing: 0.22em;
  color: #87b7b5;
  margin-bottom: 8px;
}

.eyebrow::before {
  content: '✳';
  margin-right: 9px;
  color: #a6e4dd;
}

h2 {
  margin: 0 0 14px;
  font-size: clamp(25px, 3.4vw, 38px);
  font-weight: 540;
  line-height: 1.14;
  letter-spacing: -0.05em;
  color: #eff7f6;
  text-shadow: 0 2px 30px #03090b;
}

.prompt {
  position: relative;
  text-align: left;
  border: 1px solid #3a5153;
  border-radius: 19px;
  background: rgba(17, 28, 32, 0.92);
  box-shadow: 0 15px 60px rgba(0, 0, 0, 0.5), inset 0 1px 0 rgba(255, 255, 255, 0.06);
  overflow: hidden;
  backdrop-filter: blur(12px);
  transition: border-color 180ms ease;
}

.prompt:focus-within {
  border-color: #6d9b99;
}

.prompt textarea {
  resize: none;
  border: 0;
  background: transparent;
  color: #eaf5f3;
  padding: 18px 20px 8px;
  min-height: 72px;
  width: 100%;
  outline: none;
  font: inherit;
  font-size: 15px;
  line-height: 1.55;
}

.prompt textarea::placeholder {
  color: transparent;
}

.typed-placeholder {
  position: absolute;
  top: 18px;
  left: 20px;
  right: 20px;
  pointer-events: none;
  color: #8c9e9f;
  font-size: 15px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.typed-placeholder::after {
  content: '';
  display: inline-block;
  width: 1.5px;
  height: 1em;
  background: #a7ded7;
  vertical-align: -2px;
  margin-left: 2px;
  animation: blink 1s step-end infinite;
}

@keyframes blink {
  50% { opacity: 0; }
}

.prompt-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 12px 11px 17px;
  gap: 10px;
}

.context {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #8ca5a4;
  font-size: 12px;
}

.context svg {
  width: 16px;
  height: 16px;
}

.send-btn {
  border: none;
  background: #b5e9e1;
  color: #102221;
  width: 36px;
  height: 36px;
  border-radius: 11px;
  display: grid;
  place-items: center;
  cursor: pointer;
  transition: transform 160ms cubic-bezier(.16, 1, .3, 1), opacity 160ms ease, filter 160ms ease;
}

.send-btn:disabled {
  opacity: 0.42;
  cursor: default;
}

@media (hover: hover) {
  .send-btn:not(:disabled):hover {
    filter: brightness(1.06);
    transform: translateY(-1px);
  }
}

.send-btn:not(:disabled):active {
  transform: scale(0.92);
}

.send-btn svg {
  width: 18px;
  height: 18px;
}

.starting-points {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 7px;
  margin-top: 15px;
}

.chip {
  border: 1px solid #304143;
  background: rgba(13, 23, 25, 0.82);
  color: #9db4b4;
  padding: 7px 12px;
  border-radius: 9px;
  font-size: 11.5px;
  cursor: pointer;
  transition: color 150ms ease, border-color 150ms ease, transform 140ms ease;
}

@media (hover: hover) {
  .chip:hover {
    color: #e2f5f2;
    border-color: #5c8a89;
    transform: translateY(-1px);
  }
}

.disabled-tip {
  color: #8ca5a4;
  font-size: 13px;
}

.pelagic-foot {
  display: flex;
  justify-content: space-between;
  align-items: flex-end;
  pointer-events: none;
}

.foot-right {
  text-align: right;
}

@media (prefers-reduced-motion: reduce) {
  .typed-placeholder::after { display: none; }
  .send-btn,
  .chip { transition: none; }
}
</style>
