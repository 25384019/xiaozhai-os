<script setup lang="ts">
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import { computed, ref } from 'vue'
import {
  UNIT_CATEGORIES,
  convertValue,
  findUnit,
  formatConverted,
  getUnitCategory,
  type UnitCategoryKey
} from './units'

/**
 * 单位换算面板：8 大类，线性类别用系数，温度走绝对温标单独公式。
 * 结果同时给出「目标单位值」与「同值换算表」，方便核对。
 */

const categoryKey = ref<UnitCategoryKey>('length')
const initialCategory = getUnitCategory(categoryKey.value) ?? UNIT_CATEGORIES[0]
const amountText = ref('1')
const fromKey = ref(initialCategory.defaultFrom)
const toKey = ref(initialCategory.defaultTo)

const current = computed(() => getUnitCategory(categoryKey.value) ?? UNIT_CATEGORIES[0])
const fromUnit = computed(() => findUnit(current.value, fromKey.value) ?? current.value.units[0])
const toUnit = computed(() => findUnit(current.value, toKey.value) ?? current.value.units[0])

function parseAmount(text: string): number | null {
  const cleaned = text.replace(/[,，\s]/g, '')
  if (!cleaned) return null
  const value = Number(cleaned)
  return Number.isFinite(value) ? value : null
}

const parsedAmount = computed(() => parseAmount(amountText.value))

interface ConversionView {
  ok: boolean
  error: string
  display: string
  formula: string
}

const conversion = computed<ConversionView>((): ConversionView => {
  if (!amountText.value.trim()) {
    return { ok: true, error: '', display: '', formula: '' }
  }
  if (parsedAmount.value === null) {
    return { ok: false, error: `「${amountText.value.trim()}」不是有效数字`, display: '', formula: '' }
  }
  try {
    const value = convertValue(parsedAmount.value, categoryKey.value, fromKey.value, toKey.value)
    if (!Number.isFinite(value)) {
      throw new Error('结果超出可计算范围')
    }
    const display = formatConverted(value)
    return {
      ok: true,
      error: '',
      display: `${display} ${toUnit.value.symbol}`,
      formula: `${amountText.value.trim()} ${fromUnit.value.symbol} = ${display} ${toUnit.value.symbol}`
    }
  } catch (err) {
    return {
      ok: false,
      error: err instanceof Error ? err.message : '换算失败，请检查单位或数值',
      display: '',
      formula: ''
    }
  }
})

interface SameValueRow {
  key: string
  label: string
  symbol: string
  display: string
}

const sameValueRows = computed<SameValueRow[]>(() => {
  if (parsedAmount.value === null || !conversion.value.ok) return []
  return current.value.units.map((unit) => {
    try {
      const value = convertValue(parsedAmount.value as number, categoryKey.value, fromKey.value, unit.key)
      return { key: unit.key, label: unit.label, symbol: unit.symbol, display: formatConverted(value) }
    } catch {
      return { key: unit.key, label: unit.label, symbol: unit.symbol, display: '—' }
    }
  })
})

function selectCategory(key: UnitCategoryKey): void {
  categoryKey.value = key
  const category = getUnitCategory(key)
  if (!category) return
  fromKey.value = category.defaultFrom
  toKey.value = category.defaultTo
}

function swapUnits(): void {
  const previousFrom = fromKey.value
  fromKey.value = toKey.value
  toKey.value = previousFrom
}
</script>

<template>
  <GlassPanel class="xz-panel converter-panel">
    <div class="xz-panel-title">
      <span>单位换算</span>
      <small>{{ current.description }}</small>
    </div>

    <div class="unit-categories" role="tablist" aria-label="换算类别">
      <GlassButton
        v-for="category in UNIT_CATEGORIES"
        :key="category.key"
        type="button"
        class="unit-chip"
        :class="{ active: category.key === categoryKey }"
        :data-testid="`unit-category-${category.key}`"
        role="tab"
        :aria-selected="category.key === categoryKey"
        @click="selectCategory(category.key)"
      >
        {{ category.label }}
      </GlassButton>
    </div>

    <div class="converter-grid">
      <label class="xz-label">
        <span>数值</span>
        <input
          v-model="amountText"
          class="xz-input"
          type="text"
          inputmode="decimal"
          autocomplete="off"
          data-testid="unit-amount"
          placeholder="例如 1"
        />
      </label>

      <label class="xz-label">
        <span>从</span>
        <select v-model="fromKey" class="xz-select" data-testid="unit-from">
          <option v-for="unit in current.units" :key="unit.key" :value="unit.key">
            {{ unit.label }}（{{ unit.symbol }}）
          </option>
        </select>
      </label>

      <GlassButton
        type="button"
        class="xz-btn swap-btn"
        title="交换源单位与目标单位"
        data-testid="unit-swap"
        @click="swapUnits"
      >
        ⇄ 交换
      </GlassButton>

      <label class="xz-label">
        <span>到</span>
        <select v-model="toKey" class="xz-select" data-testid="unit-to">
          <option v-for="unit in current.units" :key="unit.key" :value="unit.key">
            {{ unit.label }}（{{ unit.symbol }}）
          </option>
        </select>
      </label>
    </div>

    <div
      class="convert-result"
      :class="{ error: !conversion.ok }"
      aria-live="polite"
      data-testid="unit-result"
    >
      <template v-if="!conversion.ok">⚠ {{ conversion.error }}</template>
      <template v-else-if="conversion.display">
        <span class="convert-value">{{ conversion.display }}</span>
        <span class="convert-formula">{{ conversion.formula }}</span>
      </template>
      <template v-else>输入数值后显示换算结果</template>
    </div>

    <div class="same-value">
      <div class="xz-panel-title"><span>同值换算</span><small>同一数值在本类所有单位下的结果</small></div>
      <div v-if="sameValueRows.length === 0" class="xz-empty">暂无结果（请先输入有效数值）</div>
      <table v-else class="xz-table">
        <thead>
          <tr>
            <th>单位</th>
            <th>符号</th>
            <th>数值</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in sameValueRows" :key="row.key">
            <td>{{ row.label }}</td>
            <td class="xz-mono">{{ row.symbol }}</td>
            <td class="xz-mono" :data-testid="`unit-row-${row.key}`">{{ row.display }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </GlassPanel>
</template>

<style scoped>
.unit-categories {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 14px;
}

.unit-chip {
  padding: 5px 12px;
  border: 1px solid #b5c6f279;
  border-radius: 999px;
  background: #25375b;
  color: #d5dff4;
  font-size: 12px;
  font-family: inherit;
  cursor: pointer;
  transition: background 0.12s ease, border-color 0.12s ease, color 0.12s ease;
}

.unit-chip:hover {
  border-color: #c4d2fa;
  background: #3a527e;
}

.unit-chip.active {
  background: #bcb9ef;
  border-color: #bcb9ef;
  color: #211d39;
  font-weight: 600;
}

.converter-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.2fr) minmax(0, 1fr) auto minmax(0, 1fr);
  gap: 10px;
  align-items: end;
}

.swap-btn {
  align-self: end;
  margin-bottom: 1px;
}

.convert-result {
  margin-top: 14px;
  padding: 12px 14px;
  border-radius: 8px;
  border: 1px solid #a7b6e181;
  background: #243757;
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 10px;
  min-height: 48px;
}

.convert-result.error {
  border-color: #eca4c07a;
  background: #552f4b;
  color: #ffd6e5;
  font-size: 13px;
  line-height: 1.7;
}

.convert-value {
  font-size: 22px;
  font-weight: 700;
  color: #edf0ff;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  word-break: break-all;
}

.convert-formula {
  font-size: 12px;
  color: #bdcae5;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}

.same-value {
  margin-top: 16px;
}

@media (max-width: 767px) {
  .converter-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .swap-btn {
    justify-self: flex-start;
  }

  .convert-value {
    font-size: 19px;
  }

  .unit-categories {
    gap: 5px;
  }

  .unit-chip {
    padding: 4px 10px;
    font-size: 11px;
  }
}
</style>
