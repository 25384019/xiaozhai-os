<script setup lang="ts">
// Glass Moments 14-bell and 02-toast render real application feedback.
import type { FeedbackItem } from '@/components/biz/useFeedback'
defineProps<{ items: FeedbackItem[] }>()
defineEmits<{ dismiss: [id: number] }>()
const glyphs = { info: '✦', ok: '✓', error: '!' }
</script>

<template>
  <TransitionGroup name="glass-toast" tag="div" class="glass-notifications" aria-live="polite">
    <div v-for="item in items" :key="item.id" class="glass-message" :class="item.kind">
      <span class="feedback-glyph" aria-hidden="true">{{ glyphs[item.kind] }}</span>
      <span>{{ item.text }}</span>
      <button type="button" aria-label="关闭通知" @click="$emit('dismiss', item.id)">×</button>
    </div>
  </TransitionGroup>
</template>

<style scoped>
.glass-notifications {
  position: fixed;
  top: 64px;
  right: 24px;
  display: grid;
  gap: 8px;
  z-index: 100;
  max-width: min(500px, calc(100vw - 48px));
  pointer-events: none;
}
.glass-message {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: 10px;
  padding: 9px;
  border: 1px solid #d7e4ff73;
  border-radius: 14px;
  background: linear-gradient(145deg, #374a70ed, #202c47f6);
  color: #f4f6ff;
  box-shadow: inset 0 1px #f3f7ff5c, 0 13px 29px #0d142f69;
  backdrop-filter: blur(14px);
  overflow-wrap: anywhere;
  pointer-events: auto;
}
.feedback-glyph {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border-radius: 9px;
  background: linear-gradient(145deg, #ebf3ff, #97addc);
  color: #19294c;
  box-shadow: inset 0 1px #fff;
  font-weight: 700;
}
.error .feedback-glyph { background: linear-gradient(145deg, #ffe4ef, #e5a5bd); color: #6a2440; }
.glass-message button { border: 0; background: transparent; color: inherit; font-size: 19px; cursor: pointer; }
.glass-toast-enter-active, .glass-toast-leave-active { transition: opacity 200ms ease, transform 200ms cubic-bezier(.16,1,.3,1); }
.glass-toast-enter-from, .glass-toast-leave-to { opacity: 0; transform: translateY(-6px); }

@media (prefers-reduced-motion: reduce) {
  .glass-toast-enter-from, .glass-toast-leave-to { transform: none; }
}
</style>
