<script setup lang="ts">
// XiaoZhaiOS Glass Integrated · 5x5 Amber Pixel Thinking Matrix
import { onBeforeUnmount, onMounted, ref } from 'vue'

defineProps<{ label: string }>()
const canvas = ref<HTMLCanvasElement | null>(null)
let raf = 0
let start = 0
let reducedQuery: MediaQueryList | undefined

function draw(t: number) {
  raf = 0
  const el = canvas.value
  if (!el || document.hidden) return
  const ctx = el.getContext('2d')
  if (!ctx) return
  if (!start) start = t
  const reduced = Boolean(reducedQuery?.matches)
  ctx.clearRect(0, 0, 50, 50)
  for (let y = 0; y < 5; y++) {
    for (let x = 0; x < 5; x++) {
      const dist = Math.hypot(x - 2, y - 2)
      const alpha = reduced
        ? (x === 2 && y === 2 ? 1 : 0.12)
        : 0.1 + 0.9 * Math.pow((1 + Math.cos(dist * 2.2 - (t - start) / 240)) / 2, 3)
      ctx.fillStyle = `rgba(245, 179, 64, ${alpha})`
      ctx.fillRect(x * 9 + 4, y * 9 + 4, 5, 5)
    }
  }
  if (!reduced) {
    raf = requestAnimationFrame(draw)
  }
}

function restart() {
  cancelAnimationFrame(raf)
  raf = 0
  start = 0
  raf = requestAnimationFrame(draw)
}

onMounted(() => {
  reducedQuery = window.matchMedia('(prefers-reduced-motion: reduce)')
  reducedQuery.addEventListener('change', restart)
  document.addEventListener('visibilitychange', restart)
  restart()
})

onBeforeUnmount(() => {
  cancelAnimationFrame(raf)
  reducedQuery?.removeEventListener('change', restart)
  document.removeEventListener('visibilitychange', restart)
})
</script>

<template>
  <span class="glass-thinking" role="status" aria-live="polite">
    <canvas ref="canvas" width="50" height="50" aria-hidden="true" />
    <span>{{ label }}</span>
  </span>
</template>

<style scoped>
.glass-thinking {
  display: inline-flex;
  width: fit-content;
  align-items: center;
  gap: 9px;
  padding: 5px 11px 5px 7px;
  border: 1px solid var(--line, rgba(197, 228, 239, 0.16));
  border-radius: 11px;
  background: var(--soft, rgba(255, 255, 255, 0.06));
  color: var(--muted, #9cb0b7);
  font-size: 12px;
}

.glass-thinking canvas {
  width: 24px;
  height: 24px;
  flex: none;
}
</style>
