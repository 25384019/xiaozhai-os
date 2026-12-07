<script setup lang="ts">
// Kites Motion: AI task list that ticks itself off (771709).
import { computed } from 'vue'
import type { TaskRunStep } from '@/api/types'
import StatusPill from '@/components/biz/StatusPill.vue'
import GlassButton from './GlassButton.vue'
import GlassProgress from './GlassProgress.vue'
import GlassThinking from './GlassThinking.vue'

const props = defineProps<{ steps: TaskRunStep[] }>()
defineEmits<{ reconcile: [id: string] }>()
const complete = new Set(['SUCCEEDED', 'COMPLETED', 'DONE'])
const completedCount = computed(() => props.steps.filter(step => complete.has(step.status)).length)
const percent = computed(() => props.steps.length ? completedCount.value / props.steps.length * 100 : 0)
</script>

<template>
  <section class="glass-steps" aria-label="计划步骤">
    <header>
      <h3>计划步骤</h3><span>{{ completedCount }}/{{ steps.length }} 完成</span>
    </header>
    <GlassProgress v-if="steps.length" label="已完成步骤" :value="percent" />
    <p v-else class="xz-empty">暂无步骤快照</p>
    <ol v-if="steps.length">
      <li v-for="step in steps" :key="step.stepId">
        <span class="step-marker" :class="{ complete: complete.has(step.status) }" aria-hidden="true">
          {{ complete.has(step.status) ? '✓' : (step.stepNo ?? '·') }}
        </span>
        <div class="step-content">
          <strong>{{ step.toolKey || step.stepId }}</strong>
          <span v-if="step.toolKey" class="step-id">{{ step.stepId }}</span>
          <p v-if="step.summary">{{ step.summary }}</p>
          <GlassThinking v-if="step.status === 'RUNNING'" label="执行中" />
          <StatusPill v-else :status="step.status" />
        </div>
        <GlassButton type="button" class="xz-btn ghost small" @click="$emit('reconcile', step.stepId)">填入核对</GlassButton>
      </li>
    </ol>
  </section>
</template>

<style scoped>
.glass-steps {
  padding: 11px;
  border: 1px solid #c7d7ff3d;
  border-radius: 14px;
  background: linear-gradient(145deg,#1b304db3,#121e37ad);
  box-shadow: inset 0 1px #ebf1ff21;
}
header { display: flex; justify-content: space-between; align-items: center; gap: 10px; margin-bottom: 8px; }
h3 { margin: 0; font-size: 14px; }
header span, .step-id { color: #bac9e5; font-size: 11px; font-variant-numeric: tabular-nums; }
ol { display: grid; padding: 0; margin: 8px 0 0; list-style: none; }
li { display: grid; grid-template-columns: 24px minmax(0,1fr) auto; align-items: start; gap: 7px; padding-block: 8px; border-bottom: 1px solid #d0dcff23; }
li:last-child { border: 0; padding-bottom: 2px; }
.step-marker { display: grid; place-items: center; width: 22px; height: 22px; border-radius: 50%; border: 1px solid #cfdeff5c; font-size: 11px; }
.step-marker.complete { background: #c5d9ff; color: #1b2855; border-color: #e6eeff; }
.step-content { display: grid; justify-items: start; gap: 4px; min-width: 0; overflow-wrap: anywhere; font-size: 12px; }
.step-content p { margin: 0; color: #c5d1e8; }
</style>
