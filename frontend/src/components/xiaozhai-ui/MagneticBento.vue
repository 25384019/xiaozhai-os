<script setup lang="ts">
// 1:1 Port of XiaoZhai-UI-v0.4.0/components/magnetic-bento.html
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = defineProps<{
  links: { path: string; label: string; desc: string; glyph: string }[]
}>()

const ACCENTS: Record<string, string> = {
  '/tasks': '#d89f68',
  '/kb': '#76b8ef',
  '/memory': '#b58aef',
  '/files': '#76d489'
}

const gridRef = ref<HTMLElement | null>(null)
const panelRef = ref<HTMLElement | null>(null)
const activePath = ref('')

let positioned = false
let baseW = 1
let baseH = 1
let snapFrame = 0
let rects = new Map<string, { x: number; y: number; w: number; h: number }>()
let observer: ResizeObserver | undefined

function place(path: string) {
  const panel = panelRef.value
  const r = rects.get(path)
  if (!panel || !r) return
  panel.style.setProperty('--x', `${r.x}px`)
  panel.style.setProperty('--y', `${r.y}px`)
  panel.style.setProperty('--sx', String(r.w / baseW))
  panel.style.setProperty('--sy', String(r.h / baseH))
}

function measure() {
  const grid = gridRef.value
  const panel = panelRef.value
  if (!grid || !panel) return
  const tiles = [...grid.querySelectorAll<HTMLElement>('.tile')]
  if (!tiles.length) return
  rects = new Map(
    tiles.map((t) => [
      t.dataset.path || '',
      { x: t.offsetLeft, y: t.offsetTop, w: t.offsetWidth, h: t.offsetHeight }
    ])
  )
  const first = rects.get(tiles[0].dataset.path || '')
  if (!first) return
  baseW = first.w || 1
  baseH = first.h || 1
  panel.style.width = `${baseW}px`
  panel.style.height = `${baseH}px`
  if (activePath.value) place(activePath.value)
}

function select(path: string) {
  const panel = panelRef.value
  if (!panel || !path || path === activePath.value) return
  activePath.value = path
  if (!positioned) {
    panel.classList.add('snap')
    place(path)
    positioned = true
    cancelAnimationFrame(snapFrame)
    snapFrame = requestAnimationFrame(() => {
      panel.classList.remove('snap')
      if (activePath.value) panel.classList.add('on')
    })
  } else {
    place(path)
    panel.classList.add('on')
  }
}

function clear() {
  activePath.value = ''
  panelRef.value?.classList.remove('on')
}

function onPointerLeave(e: PointerEvent) {
  const grid = e.currentTarget as HTMLElement
  if (!grid.querySelector(':focus-visible')) clear()
}

watch(
  () => props.links.map((l) => l.path).join('|'),
  async () => {
    await nextTick()
    measure()
  }
)

onMounted(() => {
  measure()
  if (gridRef.value && 'ResizeObserver' in window) {
    observer = new ResizeObserver(measure)
    observer.observe(gridRef.value)
    gridRef.value.querySelectorAll('.tile').forEach((t) => observer?.observe(t))
  } else {
    window.addEventListener('resize', measure)
  }
})

onBeforeUnmount(() => {
  cancelAnimationFrame(snapFrame)
  observer?.disconnect()
  window.removeEventListener('resize', measure)
})
</script>

<template>
  <div ref="gridRef" class="bento" @pointerleave="onPointerLeave" @keydown.esc="clear">
    <div ref="panelRef" class="magnet" aria-hidden="true" />
    <RouterLink
      v-for="link in links"
      :key="link.path"
      :to="link.path"
      :data-path="link.path"
      :data-active="activePath === link.path ? '' : undefined"
      class="tile"
      :style="{ '--accent': ACCENTS[link.path] || 'var(--accent)' }"
      @pointerenter="select(link.path)"
      @focus="select(link.path)"
      @blur="clear"
    >
      <span class="glyph" aria-hidden="true">
        <template v-if="link.path === '/tasks'">
          <svg class="muted" viewBox="0 0 24 24"><rect x="4" y="7" width="16" height="12" rx="4" /><path d="M12 3v4M9 13h.01M15 13h.01M9.5 16h5" /></svg>
          <svg class="accent" viewBox="0 0 24 24"><rect x="4" y="7" width="16" height="12" rx="4" /><path d="M12 3v4M9 13h.01M15 13h.01M9.5 16h5" /></svg>
        </template>
        <template v-else-if="link.path === '/kb'">
          <svg class="muted" viewBox="0 0 24 24"><path d="M4 5.5A2.5 2.5 0 0 1 6.5 3H20v17H6.5A2.5 2.5 0 0 0 4 22z" /><path d="M8 7h8M8 11h6" /></svg>
          <svg class="accent" viewBox="0 0 24 24"><path d="M4 5.5A2.5 2.5 0 0 1 6.5 3H20v17H6.5A2.5 2.5 0 0 0 4 22z" /><path d="M8 7h8M8 11h6" /></svg>
        </template>
        <template v-else-if="link.path === '/memory'">
          <svg class="muted" viewBox="0 0 24 24"><circle cx="12" cy="12" r="8" /><circle cx="12" cy="12" r="3" /><path d="M12 4v2M12 18v2M4 12h2M18 12h2" /></svg>
          <svg class="accent" viewBox="0 0 24 24"><circle cx="12" cy="12" r="8" /><circle cx="12" cy="12" r="3" /><path d="M12 4v2M12 18v2M4 12h2M18 12h2" /></svg>
        </template>
        <template v-else>
          <svg class="muted" viewBox="0 0 24 24"><path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" /></svg>
          <svg class="accent" viewBox="0 0 24 24"><path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" /></svg>
        </template>
      </span>
      <strong class="label">{{ link.label }}</strong>
      <small class="description">{{ link.desc }}</small>
    </RouterLink>
    <p v-if="links.length === 0" class="empty-bento">暂无已启用的快捷入口。</p>
  </div>
</template>

<style scoped>
.bento {
  --speed: 220ms;
  position: relative;
  isolation: isolate;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
  height: 100%;
}

.magnet {
  position: absolute;
  top: 0;
  left: 0;
  width: 0;
  height: 0;
  background: var(--lens);
  box-shadow: var(--lens-shadow);
  border-radius: 12px;
  pointer-events: none;
  z-index: -1;
  opacity: 0;
  transform-origin: top left;
  transform: translate3d(var(--x, 0px), var(--y, 0px), 0) scale(var(--sx, 1), var(--sy, 1));
  transition: transform var(--speed) ease, opacity var(--speed) ease;
  will-change: transform, opacity;
}

.magnet.on {
  opacity: 1;
}

.magnet.snap {
  transition: none;
}

.tile {
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 12px 13px;
  border-radius: 12px;
  text-decoration: none;
  outline: none;
  -webkit-tap-highlight-color: transparent;
}

.tile:focus-visible {
  outline: 1px solid var(--accent-line);
  outline-offset: -2px;
}

.glyph {
  position: relative;
  display: block;
  width: 24px;
  height: 24px;
  margin: 0 0 8px;
}

.glyph svg {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.65;
  stroke-linecap: round;
  stroke-linejoin: round;
  transition: opacity var(--speed) ease;
}

.glyph .muted {
  color: var(--muted);
  opacity: 1;
}

.glyph .accent {
  color: var(--accent);
  opacity: 0;
}

.tile[data-active] .muted {
  opacity: 0;
}

.tile[data-active] .accent {
  opacity: 1;
}

.label {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--ink);
  margin-bottom: 3px;
}

.description {
  font-size: 11px;
  line-height: 1.45;
  color: var(--muted);
}

.empty-bento {
  grid-column: 1 / -1;
  margin: auto;
  font-size: 12px;
  color: var(--muted);
}

@media (prefers-reduced-motion: reduce) {
  .magnet {
    transition: opacity 100ms linear;
  }
  .glyph svg {
    transition: opacity 100ms linear;
  }
}
</style>
