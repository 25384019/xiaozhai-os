<script setup lang="ts">
import { onScopeDispose, ref } from 'vue'

defineProps<{ label: string }>()
const visible = ref(false)
const timer = window.setTimeout(() => { visible.value = true }, 300)
onScopeDispose(() => window.clearTimeout(timer))
</script>

<template>
  <div class="loading-rows" role="status" :aria-label="label">
    <template v-if="visible">
      <div v-for="index in 3" :key="index" class="loading-row" aria-hidden="true">
        <span /><span />
      </div>
    </template>
  </div>
</template>

<style scoped>
.loading-rows {
  display: grid;
  align-content: start;
  gap: 6px;
  min-height: 123px;
}

.loading-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  height: 37px;
  padding-inline: 12px;
  border-radius: 9px;
  background: #ffffff57;
  animation: route-reveal var(--xz-motion-item) var(--xz-motion-enter) both;
}

.loading-row span {
  width: 46%;
  height: 8px;
  border-radius: 4px;
  background: #c8c5dd;
}

.loading-row span:last-child { width: 17%; }

@media (prefers-reduced-motion: reduce) {
  .loading-row { animation: none; }
}
</style>
