<template>
  <button class="glass-action" type="button"><slot /></button>
</template>

<style scoped>
/* XiaoZhai UI · Liquid Precision V4 & Liquid Metal edge highlight */
.glass-action {
  position: relative;
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.42),
    inset 0 -1px 0 rgba(16, 36, 48, 0.12),
    0 3px 9px rgba(16, 36, 48, 0.08);
  transition:
    transform 150ms cubic-bezier(.16, 1, .3, 1),
    box-shadow 160ms ease,
    background-color 160ms ease,
    border-color 160ms ease;
}

@media (hover: hover) {
  .glass-action:hover:not(:disabled) {
    box-shadow:
      inset 0 1px 0 rgba(255, 255, 255, 0.65),
      inset 0 -1px 0 rgba(16, 36, 48, 0.14),
      0 5px 14px rgba(24, 64, 78, 0.14);
  }
}

.glass-action:active:not(:disabled) {
  transform: scale(0.97);
  box-shadow: inset 0 1px 4px rgba(16, 36, 48, 0.2);
}

@media (prefers-reduced-motion: reduce) {
  .glass-action { transition: none; }
  .glass-action:active:not(:disabled) { transform: none; }
}
</style>
