<script setup lang="ts">
// 基于 Reka UI Tooltip 的无头浮层：补齐原生 title 缺少的键盘可达性与 ARIA。
// 视觉仍由现有液态玻璃令牌驱动，不引入第二套样式体系。
import { TooltipContent, TooltipPortal, TooltipProvider, TooltipRoot, TooltipTrigger } from 'reka-ui'

withDefaults(
  defineProps<{
    content: string
    side?: 'top' | 'right' | 'bottom' | 'left'
    delay?: number
  }>(),
  { side: 'top', delay: 180 }
)
</script>

<template>
  <TooltipProvider :delay-duration="delay">
    <TooltipRoot>
      <TooltipTrigger as-child>
        <slot />
      </TooltipTrigger>
      <TooltipPortal>
        <TooltipContent class="glass-tooltip" :side="side" :side-offset="6">
          {{ content }}
        </TooltipContent>
      </TooltipPortal>
    </TooltipRoot>
  </TooltipProvider>
</template>

<style>
/* 内容被传送至 body，必须用非 scoped 样式 */
.glass-tooltip {
  z-index: 10000;
  max-width: 280px;
  padding: 5px 9px;
  border: 1px solid var(--border, rgba(62, 91, 105, 0.24));
  border-radius: 8px;
  background: var(--solid, #15242d);
  color: var(--ink, #17252d);
  font-size: 11.5px;
  line-height: 1.5;
  word-break: break-word;
  box-shadow: 0 8px 24px rgba(8, 22, 34, 0.28);
  backdrop-filter: blur(16px) saturate(140%);
  animation: glass-tooltip-in 120ms cubic-bezier(0.16, 1, 0.3, 1);
}

@keyframes glass-tooltip-in {
  from {
    opacity: 0;
    transform: translateY(2px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@media (prefers-reduced-motion: reduce) {
  .glass-tooltip {
    animation: none;
    backdrop-filter: none;
  }
}
</style>
