<script setup lang="ts">
// 1:1 Port of XiaoZhaiOS-glass-workspace.html Physical Proximity Magnification Dock
import { computed, onBeforeUnmount, ref } from 'vue'
import { useRoute } from 'vue-router'

export interface DockItem {
  path: string
  label: string
  glyph: string
}

const props = defineProps<{ items: DockItem[] }>()
const route = useRoute()

const dockRef = ref<HTMLElement | null>(null)
const hoveredIndex = ref(-1)
const scales = ref<number[]>([])
const offsets = ref<number[]>([])
const plateScale = ref(1)

const BASE = 46
const GAP = 8
const MAX_SCALE = 1.48
const RANGE = 138

let pointerX: number | null = null
let raf = 0

const itemCount = computed(() => props.items.length)
const baseWidth = computed(() => itemCount.value * BASE + Math.max(0, itemCount.value - 1) * GAP + 20)

function ensureArrays() {
  const n = props.items.length
  if (scales.value.length !== n) {
    scales.value = Array(n).fill(1)
    offsets.value = Array(n).fill(0)
  }
}

function stepPhysics() {
  raf = 0
  ensureArrays()
  const n = props.items.length
  if (!n) return
  const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches

  const targets = Array(n).fill(1)
  if (pointerX !== null && !reduced) {
    const startX = -((n - 1) * (BASE + GAP)) / 2
    for (let i = 0; i < n; i++) {
      const cx = startX + i * (BASE + GAP)
      const dist = Math.abs(pointerX - cx)
      if (dist < RANGE) {
        const t = Math.cos((dist / RANGE) * (Math.PI / 2))
        targets[i] = 1 + (MAX_SCALE - 1) * t * t
      }
    }
  }

  let moving = false
  const nextScales = scales.value.map((cur, i) => {
    const next = cur + (targets[i] - cur) * 0.24
    if (Math.abs(targets[i] - next) > 0.002) {
      moving = true
      return next
    }
    return targets[i]
  })
  scales.value = nextScales

  // Compute non-overlapping horizontal positions centered around 0
  const widths = nextScales.map((s) => BASE * s)
  const totalW = widths.reduce((a, b) => a + b, 0) + Math.max(0, n - 1) * GAP
  let cursor = -totalW / 2
  offsets.value = widths.map((w) => {
    const center = cursor + w / 2
    cursor += w + GAP
    return center
  })

  plateScale.value = (totalW + 20) / Math.max(1, baseWidth.value)

  if (moving) {
    raf = requestAnimationFrame(stepPhysics)
  }
}

function schedule() {
  if (!raf) raf = requestAnimationFrame(stepPhysics)
}

function onPointerMove(e: PointerEvent) {
  if (e.pointerType === 'touch' || !dockRef.value) return
  const rect = dockRef.value.getBoundingClientRect()
  pointerX = e.clientX - (rect.left + rect.width / 2)
  schedule()
}

function onPointerLeave() {
  pointerX = null
  hoveredIndex.value = -1
  schedule()
}

function isActive(path: string) {
  return route.path === path || route.path.startsWith(path + '/')
}

onBeforeUnmount(() => cancelAnimationFrame(raf))
</script>

<template>
  <div class="dock-wrap">
    <nav
      ref="dockRef"
      class="dock"
      aria-label="常用应用"
      :style="{ width: baseWidth + 80 + 'px' }"
      @pointermove="onPointerMove"
      @pointerleave="onPointerLeave"
    >
      <div class="dock-base" aria-hidden="true">
        <div
          class="dock-plate"
          :style="{ width: baseWidth + 'px', transform: `scaleX(${plateScale})` }"
        />
      </div>

      <RouterLink
        v-for="(item, i) in items"
        :key="item.path"
        :to="item.path"
        class="dock-btn"
        :class="{ active: isActive(item.path) }"
        :data-label="item.label"
        :aria-label="item.label"
        :style="{
          transform: `translate3d(calc(-50% + ${offsets[i] ?? ((i - (items.length - 1) / 2) * (BASE + GAP))}px), ${-((scales[i] ?? 1) - 1) * 14}px, 0) scale(${scales[i] ?? 1})`
        }"
        @pointerenter="hoveredIndex = i"
        @focus="hoveredIndex = i"
        @blur="hoveredIndex = -1"
      >
        <svg v-if="item.path === '/workspace'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M3 10.5 12 3l9 7.5V20a1 1 0 0 1-1 1h-5.5v-6.5h-5V21H4a1 1 0 0 1-1-1z" />
        </svg>
        <svg v-else-if="item.path === '/chat'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M21 12a8 8 0 0 1-8 8H5l-2 2V12a8 8 0 1 1 18 0Z" />
          <path d="M8 11h8M8 15h5" />
        </svg>
        <svg v-else-if="item.path === '/tasks'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <rect x="4" y="7" width="16" height="12" rx="4" />
          <path d="M12 3v4M9 13h.01M15 13h.01M9.5 16h5" />
        </svg>
        <svg v-else-if="item.path === '/kb'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M4 5.5A2.5 2.5 0 0 1 6.5 3H20v17H6.5A2.5 2.5 0 0 0 4 22z" />
          <path d="M8 7h8M8 11h6" />
        </svg>
        <svg v-else-if="item.path === '/music'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M9 18V5l12-2v13" />
          <circle cx="6" cy="18" r="3" />
          <circle cx="18" cy="16" r="3" />
        </svg>
        <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <circle cx="12" cy="12" r="3" />
          <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33h.01a1.65 1.65 0 0 0 .99-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51h.01a1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82v.01a1.65 1.65 0 0 0 1.51.99H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z" />
        </svg>
      </RouterLink>
    </nav>
  </div>
</template>

<style scoped>
.dock-wrap {
  position: fixed;
  bottom: 16px;
  left: 50%;
  transform: translateX(-50%);
  z-index: 30;
  height: 78px;
  display: flex;
  align-items: flex-end;
  justify-content: center;
  pointer-events: none;
}

.dock {
  position: relative;
  height: 64px;
  pointer-events: auto;
  isolation: isolate;
}

.dock-base {
  position: absolute;
  bottom: 0;
  left: 0;
  right: 0;
  height: 62px;
  pointer-events: none;
  display: flex;
  justify-content: center;
}

.dock-plate {
  height: 62px;
  border-radius: 20px;
  background: linear-gradient(140deg, rgba(255, 255, 255, 0.56), rgba(220, 239, 241, 0.36));
  border: 1px solid rgba(255, 255, 255, 0.72);
  box-shadow: inset 0 1px 1px #ffffff, 0 12px 32px rgba(24, 58, 70, 0.22);
  backdrop-filter: blur(26px) saturate(140%);
  transform-origin: center;
  will-change: transform;
}

:root[data-xz-theme='dark'] .dock-plate {
  background: linear-gradient(140deg, rgba(198, 232, 237, 0.2), rgba(171, 203, 210, 0.12));
  border: 1px solid rgba(217, 249, 250, 0.28);
  box-shadow: inset 0 1px 1px rgba(242, 255, 255, 0.45), 0 10px 30px rgba(3, 21, 31, 0.48);
}

.dock-btn {
  position: absolute;
  bottom: 8px;
  left: 50%;
  width: 46px;
  height: 46px;
  border-radius: 13px;
  background: linear-gradient(150deg, rgba(255, 255, 255, 0.78), rgba(215, 236, 238, 0.55));
  border: 1px solid rgba(255, 255, 255, 0.85);
  box-shadow: inset 0 1px 1px #ffffff, 0 5px 12px rgba(20, 56, 68, 0.16);
  display: grid;
  place-items: center;
  color: #1f4855;
  text-decoration: none;
  transform-origin: bottom center;
  will-change: transform;
}

:root[data-xz-theme='dark'] .dock-btn {
  background: linear-gradient(150deg, rgba(213, 246, 243, 0.24), rgba(84, 116, 131, 0.3));
  border: 1px solid rgba(198, 244, 244, 0.3);
  box-shadow: inset 0 1px 1px rgba(240, 255, 255, 0.48), 0 5px 10px rgba(0, 27, 36, 0.35);
  color: #eafff9;
}

.dock-btn svg {
  width: 22px;
  height: 22px;
}

.dock-btn.active {
  background: linear-gradient(150deg, #52a99c, #276f7b);
  border-color: rgba(255, 255, 255, 0.55);
  color: #ffffff;
}

:root[data-xz-theme='dark'] .dock-btn.active {
  background: linear-gradient(150deg, rgba(180, 248, 223, 0.56), rgba(64, 125, 125, 0.6));
  border-color: rgba(214, 255, 244, 0.55);
  color: #eafff9;
}

.dock-btn::after {
  content: attr(data-label);
  position: absolute;
  left: 50%;
  bottom: calc(100% + 9px);
  transform: translateX(-50%) translateY(3px);
  white-space: nowrap;
  color: #eaffff;
  background: rgba(21, 47, 57, 0.92);
  border: 1px solid rgba(182, 224, 225, 0.28);
  border-radius: 8px;
  font-size: 11px;
  font-weight: 550;
  padding: 4px 9px;
  opacity: 0;
  pointer-events: none;
  box-shadow: 0 6px 18px rgba(0, 16, 24, 0.32);
  transition: opacity 150ms ease, transform 160ms cubic-bezier(.16, 1, .3, 1);
}

.dock-btn:hover::after,
.dock-btn:focus-visible::after {
  opacity: 1;
  transform: translateX(-50%) translateY(0);
}

.dock-btn.active::before {
  content: '';
  position: absolute;
  bottom: -6px;
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: var(--accent);
}

:root[data-xz-theme='dark'] .dock-btn.active::before {
  background: #d7fff1;
  box-shadow: 0 0 6px #9bffd1;
}

@media (prefers-reduced-motion: reduce) {
  .dock-btn::after {
    transition: none;
  }
}
</style>
