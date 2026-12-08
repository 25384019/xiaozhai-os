<script setup lang="ts">
// 基于 Reka UI DropdownMenu 的无头菜单：补齐 ARIA menu 语义、ESC、方向键与焦点回收。
// 触发按钮由调用方通过默认插槽提供，保持现有液态玻璃按钮外观。
import { DropdownMenuContent, DropdownMenuItem, DropdownMenuPortal, DropdownMenuRoot, DropdownMenuTrigger } from 'reka-ui'

export interface GlassMenuItem {
  key: string
  label: string
  danger?: boolean
}

withDefaults(
  defineProps<{
    items: GlassMenuItem[]
    align?: 'start' | 'center' | 'end'
    disabled?: boolean
  }>(),
  { align: 'end', disabled: false }
)

const emit = defineEmits<{ select: [key: string] }>()
</script>

<template>
  <DropdownMenuRoot>
    <DropdownMenuTrigger as-child :disabled="disabled">
      <slot name="trigger" />
    </DropdownMenuTrigger>
    <DropdownMenuPortal>
      <DropdownMenuContent class="glass-menu" :align="align" :side-offset="6">
        <DropdownMenuItem
          v-for="item in items"
          :key="item.key"
          class="glass-menu-item"
          :class="{ 'is-danger': item.danger }"
          @select="emit('select', item.key)"
        >
          {{ item.label }}
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenuPortal>
  </DropdownMenuRoot>
</template>

<style>
.glass-menu {
  z-index: 10000;
  min-width: 160px;
  padding: 5px;
  border: 1px solid var(--border, rgba(62, 91, 105, 0.24));
  border-radius: 12px;
  background: var(--solid, #15242d);
  box-shadow: 0 18px 46px rgba(8, 22, 34, 0.28), inset 0 1px 0 rgba(255, 255, 255, 0.16);
  backdrop-filter: blur(22px) saturate(140%);
  animation: glass-menu-in 140ms cubic-bezier(0.16, 1, 0.3, 1);
}

.glass-menu-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 10px;
  border-radius: 8px;
  color: var(--secondary, #40545d);
  font-size: 12.5px;
  outline: none;
  cursor: pointer;
  user-select: none;
}

.glass-menu-item[data-highlighted] {
  background: var(--accent-soft, rgba(87, 165, 174, 0.13));
  color: var(--ink, #17252d);
}

.glass-menu-item.is-danger {
  color: var(--danger, #a33142);
}

.glass-menu-item.is-danger[data-highlighted] {
  background: var(--danger-bg, rgba(250, 231, 233, 0.92));
  color: var(--danger, #a33142);
}

@keyframes glass-menu-in {
  from {
    opacity: 0;
    transform: translateY(-3px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@media (prefers-reduced-motion: reduce) {
  .glass-menu {
    animation: none;
    backdrop-filter: none;
  }
}
</style>
