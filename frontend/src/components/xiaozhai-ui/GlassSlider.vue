<script setup lang="ts">
// Liquid Precision V4 Slider: semantic dual-theme tokens, glass bead thumb and live value bubble.
import { computed } from 'vue'

const props = defineProps<{
  value: number
  max: number
  step: number
  label: string
  displayValue?: string
  disabled?: boolean
}>()
defineEmits<{ change: [value: number] }>()

const fill = computed(() =>
  props.max > 0 && Number.isFinite(props.value) ? Math.min(1, Math.max(0, props.value / props.max)) : 0
)
</script>

<template>
  <span class="range-wrap" :class="{ disabled }" :style="{ '--range-fill': fill, '--range-position': fill * 100 + '%' }">
    <span class="range-rail" aria-hidden="true"><i /></span>
    <span class="lens-travel" aria-hidden="true">
      <span class="range-lens"><span class="range-value">{{ displayValue || value }}</span></span>
    </span>
    <input
      class="glass-slider"
      type="range"
      min="0"
      :max="max"
      :step="step"
      :value="value"
      :aria-label="label"
      :aria-valuetext="displayValue"
      :disabled="disabled"
      @input="$emit('change', ($event.target as HTMLInputElement).valueAsNumber)"
    />
  </span>
</template>

<style scoped>
.range-wrap {
  position: relative;
  isolation: isolate;
  display: block;
  flex: 1;
  min-width: 0;
  width: 100%;
  height: 32px;
}

.range-wrap:focus-within {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
  border-radius: 10px;
}

.glass-slider {
  position: absolute;
  inset: 0;
  z-index: 3;
  width: 100%;
  height: 100%;
  margin: 0;
  opacity: 0;
  cursor: ew-resize;
}

.range-rail {
  position: absolute;
  inset: 13px 9px auto;
  height: 6px;
  border-radius: 12px;
  border: 1px solid var(--line);
  background: var(--inset);
  box-shadow: inset 0 1px 3px rgba(0, 0, 0, 0.14);
  overflow: hidden;
}

.range-rail i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
  transform: scaleX(var(--range-fill));
  transform-origin: left center;
}

.lens-travel {
  position: absolute;
  inset: 0 9px;
  pointer-events: none;
}

.range-lens {
  position: absolute;
  left: var(--range-position);
  top: 7px;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  border: 1px solid rgba(255, 255, 255, 0.72);
  transform: translateX(-50%);
  background: linear-gradient(145deg, #ffffff, #a0c5d9);
  box-shadow: inset 0 1px 2px #ffffff, 0 2px 7px rgba(0, 0, 0, 0.25);
  transition: transform 180ms cubic-bezier(.2, .8, .2, 1);
}

.range-wrap:not(.disabled):active .range-lens {
  transform: translateX(-50%) scale(1.22);
}

.range-value {
  position: absolute;
  left: 50%;
  bottom: calc(100% + 7px);
  padding: 2px 7px;
  border: 1px solid var(--border);
  border-radius: 7px;
  background: var(--solid);
  color: var(--ink);
  box-shadow: var(--glass-shadow);
  font-size: 10px;
  white-space: nowrap;
  opacity: 0;
  transform: translate(-50%, 5px);
  transition: opacity 140ms, transform 180ms cubic-bezier(.19, .8, .26, 1);
}

.range-wrap:not(.disabled):is(:hover, :focus-within) .range-value {
  opacity: 1;
  transform: translate(-50%, 0);
}

.disabled {
  opacity: 0.45;
}

.disabled .glass-slider {
  cursor: default;
}

@media (prefers-reduced-motion: reduce) {
  .range-lens,
  .range-value {
    transition: none;
  }
  .range-value {
    transform: translate(-50%, 0);
  }
}
</style>
