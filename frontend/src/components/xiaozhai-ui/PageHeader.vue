<script setup lang="ts">
defineProps<{ title: string; description?: string }>()
</script>

<template>
  <header class="xz-ui-page-header">
    <div>
      <h1>{{ title }}</h1>
      <p v-if="description">{{ description }}</p>
    </div>
    <div v-if="$slots.default" class="xz-ui-page-actions"><slot /></div>
  </header>
</template>
