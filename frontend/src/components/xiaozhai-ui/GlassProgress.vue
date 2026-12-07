<script setup lang="ts">
// Glass Moments 23-progress-bar with a determinate business value.
import { computed } from 'vue'
const props = defineProps<{ value: number; label: string; tone?: string }>()
const percent = computed(() => Number.isFinite(props.value) ? Math.max(0, Math.min(100, props.value)) : 0)
</script>

<template>
  <div class="glass-progress" role="progressbar" :aria-label="label" :aria-valuenow="percent" :class="tone">
    <span :style="{ transform: 'scaleX(' + percent / 100 + ')' }" />
  </div>
</template>

<style scoped>
.glass-progress {
  height: 10px;
  overflow: hidden;
  border: 1px solid #d4e0ff43;
  border-radius: 99px;
  background: #0e1932aa;
  box-shadow: inset 0 1px 4px #08112780;
}
.glass-progress span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, #8d9dd8, #d6e5ff);
  transform-origin: left center;
  transition: transform 320ms cubic-bezier(.16,1,.3,1);
}
.glass-progress.warn span { background: linear-gradient(90deg, #b88054, #ffd5ae); }
.glass-progress.danger span { background: linear-gradient(90deg, #ad5878, #ffbed4); }
@media (prefers-reduced-motion: reduce) {
  .glass-progress span { transition: none; }
}
</style>
