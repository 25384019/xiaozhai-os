<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ status: string }>()

const OK_VALUES = [
  'SUCCEEDED',
  'COMPLETED',
  'ACTIVE',
  'AVAILABLE',
  'UP',
  'CONFIRMED',
  'DONE',
  'VERIFIED',
  'HEALTHY',
  'APPROVED',
  'OPEN',
  'CONSUMED',
  'LOW'
]

const WARN_VALUES = [
  'RUNNING',
  'QUEUED',
  'STREAMING',
  'PENDING',
  'PENDING_RECONCILE',
  'CANDIDATE',
  'UNVERIFIED',
  'REBUILDING',
  'DEGRADED',
  'WAITING_APPROVAL',
  'PAUSED',
  'PARTIAL',
  'EXPIRED',
  'PROCESSING',
  'MEDIUM'
]

const DANGER_VALUES = [
  'FAILED',
  'ERROR',
  'REJECTED',
  'REVOKED',
  'AUTH_FAILED',
  'CONFLICT_PENDING',
  'DELETED',
  'TIMEOUT',
  'CANCELLED',
  'INVALIDATED',
  'RATE_LIMITED',
  'MISSING_FILE',
  'HIGH'
]

const tone = computed(() => {
  const value = (props.status || '').toUpperCase()
  if (OK_VALUES.includes(value)) return 'ok'
  if (WARN_VALUES.includes(value)) return 'warn'
  if (DANGER_VALUES.includes(value)) return 'danger'
  return 'muted'
})
</script>

<template>
  <span class="xz-pill glass-badge" :class="tone">{{ status || 'UNKNOWN' }}</span>
</template>

<style scoped>
.glass-badge {
  gap: 5px;
  padding-inline: 8px;
  border: 1px solid var(--line, #cbd5e1);
  border-radius: 999px;
  background: var(--inset, #f1f5f9);
  color: var(--secondary, #475569);
}
.glass-badge.ok {
  border-color: var(--good-line, #b1d7c1);
  background: var(--good-bg, #e0f2e9);
  color: var(--good, #21664b);
}
.glass-badge.warn {
  border-color: var(--warn-line, #e2c48f);
  background: var(--warn-bg, #fff1dc);
  color: var(--warn, #8a5419);
}
.glass-badge.danger {
  border-color: var(--danger-line, #e8b4be);
  background: var(--danger-bg, #fae7e9);
  color: var(--danger, #a33142);
}
</style>
