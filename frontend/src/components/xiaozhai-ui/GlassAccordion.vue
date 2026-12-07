<script setup lang="ts">
// Glass Moments 19-accordion, retaining native summary semantics.
defineProps<{ label: string }>()
</script>

<template>
  <details class="glass-accordion">
    <summary>{{ label }}</summary>
    <div class="accordion-body"><slot /></div>
  </details>
</template>

<style scoped>
.glass-accordion summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  list-style: none;
  cursor: pointer;
  font-weight: 650;
}
summary::-webkit-details-marker { display: none; }
summary::after {
  content: '+';
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border: 1px solid var(--border);
  border-radius: 7px;
  background: var(--soft);
  color: var(--secondary);
  transition: transform 220ms cubic-bezier(.16,1,.3,1);
}
details[open] summary::after { transform: rotate(45deg); }
.accordion-body { padding-top: 12px; }
@media (prefers-reduced-motion: reduce) {
  summary::after { transition: none; }
}
</style>
