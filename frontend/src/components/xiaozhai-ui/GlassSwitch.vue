<script setup lang="ts">
// XiaoZhai UI / Liquid Precision V4 Toggle Switch (dual-theme semantic tokens)
defineProps<{ checked: boolean; disabled?: boolean; label: string }>()
defineEmits<{ toggle: [] }>()
</script>

<template>
  <button
    class="glass-switch"
    type="button"
    role="switch"
    :aria-label="label"
    :aria-checked="checked"
    :disabled="disabled"
    @click="$emit('toggle')"
  >
    <span aria-hidden="true" />
  </button>
</template>

<style scoped>
.glass-switch {
  position: relative;
  display: inline-flex;
  flex: none;
  align-items: center;
  width: 48px;
  height: 28px;
  padding: 3px;
  border: 1px solid var(--border);
  border-radius: 999px;
  background: var(--inset);
  box-shadow: inset 0 2px 5px rgba(7, 21, 28, 0.14);
  cursor: pointer;
  isolation: isolate;
  transition: border-color 180ms ease, opacity 180ms ease;
}

.glass-switch::before {
  content: '';
  position: absolute;
  inset: -1px;
  border-radius: inherit;
  background: var(--accent);
  opacity: 0;
  transition: opacity 240ms ease;
  z-index: 0;
}

.glass-switch span {
  position: relative;
  z-index: 1;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: linear-gradient(145deg, #ffffff, #bfd8df);
  box-shadow: inset 0 1px 0 #ffffff, 0 2px 6px rgba(20, 46, 60, 0.34);
  transform: translateX(0);
  transition: transform 300ms cubic-bezier(.18, .78, .25, 1);
}

.glass-switch[aria-checked='true'] {
  border-color: transparent;
}

.glass-switch[aria-checked='true']::before {
  opacity: 0.92;
}

.glass-switch[aria-checked='true'] span {
  transform: translateX(20px);
}

.glass-switch:active:not(:disabled) span {
  transform: translateX(1px) scale(1.14, 0.94);
}

.glass-switch[aria-checked='true']:active:not(:disabled) span {
  transform: translateX(19px) scale(1.14, 0.94);
}

.glass-switch:disabled {
  opacity: 0.55;
  cursor: wait;
}

@media (prefers-reduced-motion: reduce) {
  .glass-switch::before,
  .glass-switch span {
    transition: none;
  }
}
</style>
