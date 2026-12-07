<script setup lang="ts" generic="T extends string">
// Glass Moments tab indicator and Liquid Precision segmented control.
import { computed } from 'vue'

const props = defineProps<{ options: readonly { value: T; label: string; testId?: string }[]; label: string; tabs?: boolean; disabled?: boolean }>()
const selected = defineModel<T>({ required: true })
const selectedIndex = computed(() => props.options.findIndex((option) => option.value === selected.value))

function navigate(event: KeyboardEvent) {
  if (!props.tabs || props.disabled || !props.options.length) return
  const count = props.options.length
  const offset = event.key === 'ArrowLeft' ? -1 : event.key === 'ArrowRight' ? 1 : 0
  if (!offset && event.key !== 'Home' && event.key !== 'End') return
  event.preventDefault()
  const index = event.key === 'Home' ? 0 : event.key === 'End' ? count - 1 : (selectedIndex.value + offset + count) % count
  selected.value = props.options[index].value
  const group = event.currentTarget as HTMLElement
  group.querySelectorAll('button')[index]?.focus()
}
</script>

<template>
  <div
    class="segmented"
    :role="tabs ? 'tablist' : 'group'"
    @keydown="navigate"
    :aria-label="label"
    :style="{ '--segments': Math.max(1, options.length), '--selected': selectedIndex }"
  >
    <span v-if="selectedIndex >= 0" class="glass-indicator" aria-hidden="true" />
    <button
      v-for="option in options"
      :key="option.value"
      type="button"
      :role="tabs ? 'tab' : undefined"
      :aria-selected="tabs ? option.value === selected : undefined"
      :aria-pressed="tabs ? undefined : option.value === selected"
      :tabindex="tabs && option.value !== selected ? -1 : undefined"
      :data-testid="option.testId"
      :disabled="disabled"
      @click="selected = option.value"
    >
      {{ option.label }}
    </button>
  </div>
</template>

<style scoped>
.segmented {
  --segment-inset: 3px;
  position: relative;
  isolation: isolate;
  display: inline-grid;
  grid-template-columns: repeat(var(--segments), 1fr);
  padding: var(--segment-inset);
  border: 1px solid var(--line, #a4a8c2);
  border-radius: 12px;
  background: var(--inset, #dfe2f0);
}

.glass-indicator {
  position: absolute;
  inset: var(--segment-inset) auto var(--segment-inset) var(--segment-inset);
  z-index: -1;
  box-sizing: border-box;
  width: calc((100% - 2 * var(--segment-inset)) / var(--segments));
  border: 1px solid var(--accent-line, #ecf4ffa3);
  border-radius: 9px;
  background: linear-gradient(120deg, rgba(255, 255, 255, 0.22) 0%, transparent 40%, rgba(153, 217, 226, 0.16) 100%), var(--lens, #ffffffd9);
  box-shadow: var(--lens-shadow, 0 3px 8px #121e3e22);
  transform: translateX(calc(var(--selected) * 100%));
  transition: transform 260ms cubic-bezier(.2, .8, .25, 1);
}

.segmented button {
  min-width: 50px;
  padding: 6px 12px;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: var(--secondary, #4d526c);
  font: inherit;
  font-size: 12px;
  white-space: nowrap;
  cursor: pointer;
  transition: color var(--xz-motion-control, 140ms), transform var(--xz-motion-control, 140ms);
}

.segmented button:is([aria-pressed='true'], [aria-selected='true']) {
  color: var(--ink, #17252d);
  font-weight: 650;
}

@media (hover: hover) {
  .segmented button:not([aria-pressed='true']):not([aria-selected='true']):hover { color: var(--ink, #17252d); }
}

.segmented button:active { transform: scale(.97); }

@media (prefers-reduced-motion: reduce) {
  .glass-indicator { transition: none; }
  .segmented button:active { transform: none; }
}
</style>
