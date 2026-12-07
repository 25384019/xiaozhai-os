<script setup lang="ts">
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import { nextTick, ref } from 'vue'
import {
  CalculatorError,
  clearHistory,
  createHistoryEntry,
  evaluateExpression,
  loadHistory,
  saveHistory,
  type CalcHistoryEntry
} from './calculator'

/**
 * 计算器面板：表达式输入 + 按钮键盘 + 历史记录。
 * 求值全部走 calculator.ts 的 tokenizer/parser，不使用 eval。
 */

const expression = ref('')
const resultText = ref('')
const errorText = ref('')
const history = ref<CalcHistoryEntry[]>(loadHistory())
const inputRef = ref<HTMLInputElement | null>(null)

function focusInput(): void {
  void nextTick(() => inputRef.value?.focus())
}

function append(token: string): void {
  errorText.value = ''
  expression.value += token
  focusInput()
}

function backspace(): void {
  errorText.value = ''
  expression.value = expression.value.slice(0, -1)
  focusInput()
}

function resetAll(): void {
  expression.value = ''
  resultText.value = ''
  errorText.value = ''
  focusInput()
}

function calculate(): void {
  const raw = expression.value.trim()
  if (!raw) {
    resultText.value = ''
    errorText.value = '请输入算式，例如 (1.5 + 2) × 3'
    return
  }
  try {
    const result = evaluateExpression(raw)
    resultText.value = result.display
    errorText.value = ''
    const entry = createHistoryEntry(raw, result.display)
    history.value = [entry, ...history.value].slice(0, 50)
    saveHistory(history.value)
  } catch (err) {
    resultText.value = ''
    errorText.value = err instanceof CalculatorError ? err.message : '表达式解析失败，请检查输入'
  }
}

function reuse(entry: CalcHistoryEntry): void {
  expression.value = entry.expression
  resultText.value = entry.display
  errorText.value = ''
  focusInput()
}

function clearAllHistory(): void {
  history.value = []
  clearHistory()
}
</script>

<template>
  <GlassPanel class="xz-panel calc-panel">
    <div class="xz-panel-title">
      <span>计算器</span>
      <small>四则运算 · 小数 · 括号 · 百分比 · 手写解析器（无 eval）</small>
    </div>

    <div class="calc-display">
      <input
        ref="inputRef"
        v-model="expression"
        class="xz-input calc-input"
        type="text"
        inputmode="text"
        autocomplete="off"
        spellcheck="false"
        placeholder="例如 (1.5 + 2) × 3 - 10%"
        data-testid="calc-input"
        @keyup.enter="calculate"
      />
      <div
        class="calc-result"
        :class="{ error: Boolean(errorText) }"
        aria-live="polite"
        data-testid="calc-result"
      >
        <template v-if="errorText">⚠ {{ errorText }}</template>
        <template v-else-if="resultText">= {{ resultText }}</template>
        <template v-else>输入算式后按 Enter 或「=」求值</template>
      </div>
    </div>

    <div class="calc-keys">
      <GlassButton type="button" class="calc-key fn" data-testid="calc-clear" @click="resetAll">C</GlassButton>
      <GlassButton type="button" class="calc-key fn" data-testid="calc-backspace" @click="backspace">⌫</GlassButton>
      <GlassButton type="button" class="calc-key fn" @click="append('(')">(</GlassButton>
      <GlassButton type="button" class="calc-key fn" @click="append(')')">)</GlassButton>

      <GlassButton type="button" class="calc-key" @click="append('7')">7</GlassButton>
      <GlassButton type="button" class="calc-key" @click="append('8')">8</GlassButton>
      <GlassButton type="button" class="calc-key" @click="append('9')">9</GlassButton>
      <GlassButton type="button" class="calc-key op" @click="append('/')">÷</GlassButton>

      <GlassButton type="button" class="calc-key" @click="append('4')">4</GlassButton>
      <GlassButton type="button" class="calc-key" @click="append('5')">5</GlassButton>
      <GlassButton type="button" class="calc-key" @click="append('6')">6</GlassButton>
      <GlassButton type="button" class="calc-key op" @click="append('*')">×</GlassButton>

      <GlassButton type="button" class="calc-key" @click="append('1')">1</GlassButton>
      <GlassButton type="button" class="calc-key" @click="append('2')">2</GlassButton>
      <GlassButton type="button" class="calc-key" @click="append('3')">3</GlassButton>
      <GlassButton type="button" class="calc-key op" @click="append('-')">−</GlassButton>

      <GlassButton type="button" class="calc-key" @click="append('0')">0</GlassButton>
      <GlassButton type="button" class="calc-key" @click="append('.')">.</GlassButton>
      <GlassButton type="button" class="calc-key" @click="append('%')">%</GlassButton>
      <GlassButton type="button" class="calc-key op" @click="append('+')">+</GlassButton>

      <GlassButton
        type="button"
        class="calc-key equals"
        data-testid="calc-equals"
        @click="calculate"
      >
        =
      </GlassButton>
    </div>

    <p class="calc-hint">
      百分比语义：`200 × 15% = 30`；`200 + 10% = 220`（加减按左操作数的比例计算）
    </p>

    <div class="calc-history">
      <div class="xz-panel-title history-title">
        <span>历史记录</span>
        <GlassButton
          type="button"
          class="xz-btn ghost small"
          :disabled="history.length === 0"
          data-testid="calc-clear-history"
          @click="clearAllHistory"
        >
          清空历史
        </GlassButton>
      </div>
      <div v-if="history.length === 0" class="xz-empty">暂无历史记录，算完一条就会出现在这里。</div>
      <ul v-else class="history-list" data-testid="calc-history">
        <li v-for="entry in history" :key="entry.id">
          <GlassButton type="button" class="history-item" :title="`点击复用：${entry.expression}`" @click="reuse(entry)">
            <span class="history-expr">{{ entry.expression }}</span>
            <span class="history-result">= {{ entry.display }}</span>
          </GlassButton>
        </li>
      </ul>
    </div>
  </GlassPanel>
</template>

<style scoped>
.calc-display {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 12px;
}

.calc-input {
  font-size: 18px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  padding: 10px 12px;
}

.calc-result {
  min-height: 42px;
  padding: 8px 12px;
  border-radius: 8px;
  background: #192a47;
  border: 1px solid #a8b9eb60;
  font-size: 22px;
  font-weight: 600;
  color: #f4f6ff;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  word-break: break-all;
}

.calc-result.error {
  color: #ffd3e5;
  background: #58334c;
  border-color: #e39fb475;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.7;
}

.calc-keys {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}

.calc-key {
  padding: 12px 8px;
  border: 1px solid #a8b9eb60;
  border-radius: 8px;
  background: linear-gradient(150deg,#9eb7eb44,#41608c55);
  color: #f4f6ff;
  font-size: 16px;
  font-family: inherit;
  cursor: pointer;
  transition: background 0.12s ease, border-color 0.12s ease;
}

.calc-key:hover {
  background: #56709a;
  border-color: #c2cdf4;
}

.calc-key:active {
  background: #344b74;
}

.calc-key.op {
  background: #5e5289;
  border-color: #c3bafa7a;
  color: #f5eeff;
  font-weight: 700;
}

.calc-key.fn {
  background: #192a47;
  color: #cbd7f1;
}

.calc-key.equals {
  grid-column: span 4;
  background: linear-gradient(145deg,#e5eaff,#b6b9ee);
  border-color: #e3e6ff;
  color: #202a4a;
  font-weight: 700;
  font-size: 18px;
}

.calc-key.equals:hover {
  background: #edeaff;
  border-color: #f5eeff;
}

.calc-hint {
  margin: 10px 0 0;
  font-size: 11px;
  color: #bdcbe8;
  line-height: 1.6;
}

.calc-history {
  margin-top: 16px;
  border-top: 1px solid #c6d4ff36;
  padding-top: 12px;
}

.history-title {
  margin-bottom: 8px;
}

.history-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 240px;
  overflow-y: auto;
}

.history-item {
  width: 100%;
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding: 7px 10px;
  border: 1px solid #a8b9eb60;
  border-radius: 7px;
  background: linear-gradient(150deg,#9eb7eb44,#41608c55);
  cursor: pointer;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  text-align: left;
}

.history-item:hover {
  border-color: #c3bafa7a;
  background: #455e88;
}

.history-expr {
  font-size: 12px;
  color: #cbd7f1;
  word-break: break-all;
}

.history-result {
  flex: none;
  font-size: 13px;
  font-weight: 600;
  color: #f4f6ff;
}

@media (max-width: 767px) {
  .calc-input {
    font-size: 16px;
  }

  .calc-result {
    font-size: 19px;
  }

  .calc-key {
    padding: 10px 6px;
    font-size: 15px;
  }

  .calc-history {
    margin-top: 12px;
  }
}
</style>
