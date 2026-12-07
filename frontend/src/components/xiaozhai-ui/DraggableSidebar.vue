<script setup lang="ts">
// Glass Integrated Draggable & Collapsible Floating Sidebar
import { computed, ref } from 'vue'

const props = defineProps<{ collapsed?: boolean }>()
const emit = defineEmits<{ 'update:collapsed': [value: boolean] }>()

const fullWidth = ref(236)
const dragging = ref(false)
let drag: { id: number; startX: number; startWidth: number; raw: number } | undefined

const currentWidth = computed(() => (props.collapsed ? 68 : fullWidth.value))

function resize(next: number) {
  if (next < 126) {
    emit('update:collapsed', true)
    return
  }
  if (props.collapsed) emit('update:collapsed', false)
  fullWidth.value = Math.min(300, Math.max(196, next))
}

function start(event: PointerEvent) {
  if (event.button !== 0 || drag) return
  const handle = event.currentTarget as HTMLElement
  handle.focus()
  handle.setPointerCapture(event.pointerId)
  dragging.value = true
  drag = { id: event.pointerId, startX: event.clientX, startWidth: currentWidth.value, raw: currentWidth.value }
}

function move(event: PointerEvent) {
  if (drag?.id !== event.pointerId) return
  drag.raw = drag.startWidth + event.clientX - drag.startX
  resize(drag.raw)
}

function stop(event: PointerEvent) {
  if (drag?.id === event.pointerId) {
    drag = undefined
    dragging.value = false
  }
}
</script>

<template>
  <aside
    class="glass-sidebar"
    :class="{ collapsed, dragging }"
    :style="{ width: currentWidth + 'px', flexBasis: currentWidth + 'px' }"
  >
    <slot />
    <div
      class="resize-handle"
      role="separator"
      tabindex="0"
      aria-label="拖动调整侧栏宽度，或双击折叠"
      aria-orientation="vertical"
      :aria-valuenow="currentWidth"
      :aria-valuemin="68"
      :aria-valuemax="300"
      @pointerdown.prevent="start"
      @pointermove="move"
      @pointerup="stop"
      @lostpointercapture="stop"
      @dblclick="emit('update:collapsed', !collapsed)"
      @keydown.left.prevent="emit('update:collapsed', true)"
      @keydown.right.prevent="emit('update:collapsed', false)"
    />
  </aside>
</template>

<style scoped>
.glass-sidebar {
  position: relative;
  display: flex;
  flex: 0 0 auto;
  flex-direction: column;
  min-height: 0;
  border-radius: 22px;
  border: 1px solid var(--line);
  background: linear-gradient(155deg, rgba(255, 255, 255, 0.16), transparent 50%), var(--surface);
  color: var(--ink);
  box-shadow: var(--glass-shadow);
  backdrop-filter: blur(23px) saturate(145%);
  overflow: hidden;
  transition: width 260ms var(--ease, cubic-bezier(.2, .75, .25, 1)), flex-basis 260ms var(--ease, cubic-bezier(.2, .75, .25, 1));
}

:root[data-xz-theme='dark'] .glass-sidebar {
  background: linear-gradient(155deg, rgba(193, 235, 246, 0.03), transparent 50%), var(--surface);
}

.glass-sidebar.dragging {
  transition: none;
  user-select: none;
}

.resize-handle {
  position: absolute;
  display: grid;
  place-items: center;
  inset: 72px -4px 12px auto;
  width: 12px;
  cursor: col-resize;
  touch-action: none;
  z-index: 5;
}

.resize-handle::before {
  content: '';
  width: 3px;
  height: 34px;
  border-radius: 4px;
  background: var(--accent);
  opacity: 0;
  transition: opacity 150ms ease;
}

.resize-handle:focus-visible { outline: none; }

.resize-handle:is(:hover, :focus-visible)::before,
.glass-sidebar.dragging .resize-handle::before {
  opacity: 0.78;
}

@media (prefers-reduced-motion: reduce) {
  .glass-sidebar {
    transition: none;
  }
}
</style>
