<script setup lang="ts">
import PrecisionSegmented from '@/components/xiaozhai-ui/PrecisionSegmented.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import { ref } from 'vue'
import CalculatorPanel from '@/components/biz/CalculatorPanel.vue'
import UnitConverterPanel from '@/components/biz/UnitConverterPanel.vue'
import '@/components/biz/biz.css'

/** 计算器与单位换算页（AC-TOOL-001），两个面板共享一个响应式页面。 */

type CalculatorTab = 'calc' | 'units'

const tab = ref<CalculatorTab>('calc')
</script>

<template>
  <div class="xz-page calculator-page">
    <PageHeader title="计算器">
      <PrecisionSegmented
        v-model="tab" tabs label="计算器模式"
        :options="[
          { value: 'calc', label: '计算器', testId: 'tab-calculator' },
          { value: 'units', label: '单位换算', testId: 'tab-units' }
        ]"
      />
    </PageHeader>

    <CalculatorPanel v-if="tab === 'calc'" />
    <UnitConverterPanel v-else />
  </div>
</template>

<style scoped>
.calculator-page { max-width: 920px; }
</style>
