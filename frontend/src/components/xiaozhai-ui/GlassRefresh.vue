<script setup lang="ts">
// XiaoZhai UI / Liquid Precision V4 · 21-Refresh (Decelerating Rotor + Live Status)
import { onBeforeUnmount, ref, watch } from 'vue'

const props = defineProps<{
  busy?: boolean
  square?: boolean
  statusText?: string
}>()

const rotor = ref<HTMLElement | null>(null)
const justSynced = ref(false)
const userClicked = ref(false)
let spinAnim: Animation | null = null
let syncedTimer: number | null = null

function getCurrentAngle(el: HTMLElement): number {
  try {
    const m = new DOMMatrixReadOnly(getComputedStyle(el).transform)
    return ((Math.atan2(m.b, m.a) * 180) / Math.PI % 360 + 360) % 360
  } catch {
    return 0
  }
}

watch(
  () => props.busy,
  (isBusy, wasBusy) => {
    const el = rotor.value
    const reduced = typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
    if (syncedTimer !== null) {
      window.clearTimeout(syncedTimer)
      syncedTimer = null
    }
    if (!el || reduced) {
      if (wasBusy && !isBusy && userClicked.value) {
        userClicked.value = false
        justSynced.value = true
        syncedTimer = window.setTimeout(() => { justSynced.value = false }, 1800)
      }
      return
    }
    const angle = getCurrentAngle(el)
    spinAnim?.cancel()
    spinAnim = null
    if (isBusy) {
      justSynced.value = false
      spinAnim = el.animate(
        [{ transform: `rotate(${angle}deg)` }, { transform: `rotate(${angle + 360}deg)` }],
        { duration: 720, iterations: Infinity, easing: 'linear' }
      )
    } else if (wasBusy) {
      const remaining = 360 - angle
      const target = remaining < 25 ? angle + 360 : 360
      const duration = Math.max(220, Math.min(520, (target - angle) * 1.45))
      spinAnim = el.animate(
        [{ transform: `rotate(${angle}deg)` }, { transform: `rotate(${target}deg)` }],
        { duration, easing: 'cubic-bezier(.16, .78, .22, 1)' }
      )
      if (userClicked.value) {
        userClicked.value = false
        justSynced.value = true
        syncedTimer = window.setTimeout(() => { justSynced.value = false }, 1800)
      }
    }
  }
)

onBeforeUnmount(() => {
  spinAnim?.cancel()
  if (syncedTimer !== null) window.clearTimeout(syncedTimer)
})
</script>

<template>
  <button
    class="precision-refresh"
    :class="{ 'is-square': square, 'is-busy': busy, 'is-synced': justSynced }"
    type="button"
    :disabled="busy"
    :aria-busy="busy"
    @click="userClicked = true"
  >
    <span class="refresh-well" aria-hidden="true">
      <span ref="rotor" class="refresh-rotor">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.85" stroke-linecap="round" stroke-linejoin="round">
          <path d="M5 10a7.5 7.5 0 1 1 .9 7.2M5 10V4m0 6h6" />
        </svg>
      </span>
    </span>
    <span class="refresh-label">
      <template v-if="busy">正在刷新…</template>
      <template v-else-if="justSynced">{{ statusText || '刚刚刷新' }}</template>
      <slot v-else>刷新</slot>
    </span>
  </button>
</template>

<style scoped>
.precision-refresh {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-height: 36px;
  padding: 4px 12px 4px 5px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: var(--lens);
  color: var(--ink);
  box-shadow: var(--lens-shadow);
  font-size: 12px;
  font-weight: 550;
  cursor: pointer;
  white-space: nowrap;
  touch-action: manipulation;
  transition: transform 180ms cubic-bezier(.2, .8, .2, 1), border-color 180ms ease, box-shadow 180ms ease;
}

.precision-refresh.is-square {
  flex-direction: column;
  gap: 5px;
  padding: 0;
  border: 0;
  background: transparent;
  box-shadow: none;
}

.refresh-well {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: 8px;
  border: 1px solid var(--line);
  background: var(--soft);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.35);
  transition: transform 160ms cubic-bezier(.2, .8, .2, 1), border-color 180ms ease, box-shadow 180ms ease;
}

.precision-refresh.is-square .refresh-well {
  width: 44px;
  height: 44px;
  border-radius: 14px;
  border: 1px solid var(--border);
  background: var(--lens);
  box-shadow: var(--lens-shadow);
}

.refresh-rotor {
  display: grid;
  place-items: center;
  width: 16px;
  height: 16px;
  transform-origin: 50% 50%;
}

.precision-refresh.is-square .refresh-rotor {
  width: 22px;
  height: 22px;
}

.refresh-rotor svg {
  width: 100%;
  height: 100%;
  display: block;
}

.refresh-label {
  color: var(--secondary);
  font-variant-numeric: tabular-nums;
  transition: color 160ms ease;
}

.precision-refresh.is-square .refresh-label {
  font-size: 11px;
  color: var(--muted);
}

.precision-refresh.is-busy .refresh-label,
.precision-refresh.is-synced .refresh-label {
  color: var(--accent-ink);
}

@media (hover: hover) {
  .precision-refresh:not(.is-square):hover:not(:disabled) {
    border-color: var(--accent-line);
    transform: translateY(-1px);
  }
  .precision-refresh.is-square:hover:not(:disabled) .refresh-well {
    border-color: var(--accent-line);
    transform: translateY(-1px);
  }
}

.precision-refresh:not(.is-square):active:not(:disabled) {
  transform: scale(0.96);
}

.precision-refresh.is-square:active:not(:disabled) .refresh-well {
  transform: scale(0.94);
}

.precision-refresh:disabled {
  cursor: progress;
  opacity: 0.9;
}

@media (prefers-reduced-motion: reduce) {
  .precision-refresh,
  .refresh-well {
    transition: none;
  }
  .precision-refresh:hover,
  .precision-refresh:active,
  .precision-refresh.is-square:hover .refresh-well,
  .precision-refresh.is-square:active .refresh-well {
    transform: none;
  }
}
</style>
