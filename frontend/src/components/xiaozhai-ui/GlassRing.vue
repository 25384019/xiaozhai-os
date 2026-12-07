<script setup lang="ts">
// Glass Moments 07-progress-ring, with the live countdown in its center.
import { computed } from 'vue'
const props = defineProps<{ fraction: number; label: string }>()
const progress = computed(() => Math.max(0, Math.min(1, props.fraction)))
</script>

<template>
  <div class="glass-ring" :aria-label="label" role="group">
    <svg viewBox="0 0 120 120" aria-hidden="true">
      <circle class="track" cx="60" cy="60" r="52" />
      <circle class="arc" pathLength="1" cx="60" cy="60" r="52" :stroke-dasharray="progress + ' 1'" />
    </svg>
    <div class="ring-value"><slot /></div>
  </div>
</template>

<style scoped>
.glass-ring {
  position: relative;
  display: grid;
  place-items: center;
  width: 145px;
  height: 145px;
  margin: 0 auto 16px;
  border: 1px solid #c7d8ff66;
  border-radius: 50%;
  background: radial-gradient(circle, #2a3b5b, #182844 75%);
  box-shadow: inset 0 1px #e5efff59, 0 8px 23px #08122d65;
}
svg { position: absolute; inset: 0; width: 100%; height: 100%; transform: rotate(-90deg); }
circle { fill: none; stroke-width: 5px; }
.track { stroke: #d2e2ff32; }
.arc { stroke: #c9d9ff; stroke-linecap: round; }
.ring-value { position: relative; font-size: 26px; font-variant-numeric: tabular-nums; }
</style>
