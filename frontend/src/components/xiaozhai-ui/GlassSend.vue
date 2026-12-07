<script setup lang="ts">
// XiaoZhaiOS Glass Integrated · Liquid Chrome Metal Send Button
import { ref } from 'vue'

defineProps<{ disabled?: boolean; pending?: boolean }>()
const chromeAngle = ref('155deg')

function onPointerMove(e: PointerEvent) {
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
  const el = e.currentTarget as HTMLElement
  const r = el.getBoundingClientRect()
  const dx = e.clientX - (r.x + r.width / 2)
  chromeAngle.value = `${155 + (dx / Math.max(24, r.width)) * 42}deg`
}

function onPointerLeave() {
  chromeAngle.value = '155deg'
}
</script>

<template>
  <button
    class="glass-send"
    type="submit"
    :disabled="disabled || pending"
    :aria-busy="pending"
    :aria-label="pending ? '正在提交消息' : '发送消息'"
    :title="pending ? '正在提交消息' : '发送消息'"
    :style="{ '--chrome-angle': chromeAngle }"
    @pointermove="onPointerMove"
    @pointerleave="onPointerLeave"
  >
    <span aria-hidden="true">{{ pending ? '…' : '↑' }}</span>
  </button>
</template>

<style scoped>
.glass-send {
  display: grid;
  flex: none;
  place-items: center;
  width: 42px;
  height: 42px;
  padding: 0;
  border: 1px solid rgba(225, 245, 255, 0.56);
  border-radius: 50%;
  background: linear-gradient(
    var(--chrome-angle, 155deg),
    #eaf8ff 4%,
    #9fb5c8 25%,
    #f8feff 38%,
    #7992a6 57%,
    #c3d9e7 73%,
    #e7f2f8 100%
  );
  color: #142a32;
  box-shadow: inset 0 1px 0 #ffffff, 0 5px 14px rgba(0, 0, 0, 0.22);
  font: 650 23px/1 system-ui;
  cursor: pointer;
  transition:
    transform 180ms cubic-bezier(.2, .75, .25, 1),
    filter 180ms ease,
    opacity 160ms ease;
}

.glass-send:disabled {
  opacity: 0.42;
  cursor: not-allowed;
}

@media (hover: hover) {
  .glass-send:not(:disabled):hover {
    transform: scale(1.04);
    filter: brightness(1.08);
  }
}

.glass-send:not(:disabled):active {
  transform: scale(0.95);
}

.glass-send:not(:disabled):active span {
  transform: translateY(-1.5px);
}

.glass-send span {
  transition: transform 140ms cubic-bezier(.16, 1, .3, 1);
}

@media (prefers-reduced-motion: reduce) {
  .glass-send,
  .glass-send span {
    transition: none;
  }
  .glass-send:not(:disabled):hover,
  .glass-send:not(:disabled):active,
  .glass-send:not(:disabled):active span {
    transform: none;
  }
}
</style>
