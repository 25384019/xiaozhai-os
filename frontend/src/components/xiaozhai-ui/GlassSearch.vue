<script setup lang="ts">
// XiaoZhai UI / Glass Moments 13-search.
const model = defineModel<string>({ required: true })
defineProps<{ label: string; busy?: boolean }>()
defineEmits<{ search: [] }>()
</script>

<template>
  <form class="glass-search" role="search" @submit.prevent="$emit('search')">
    <span aria-hidden="true" class="search-glyph" />
    <input v-model="model" type="search" :aria-label="label" :placeholder="label" />
    <button type="submit" :disabled="busy || !model.trim()">{{ busy ? '搜索中…' : '搜索' }}</button>
  </form>
</template>

<style scoped>
.glass-search {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 5px 5px 5px 12px;
  border: 1px solid #c4d4ff65;
  border-radius: 13px;
  background: linear-gradient(155deg,#b9cbff2b,#172844b0);
  box-shadow: inset 0 1px #d9e6ff36, 0 5px 18px #101a3650;
}
.search-glyph {
  position: relative;
  width: 10px;
  height: 10px;
  border: 2px solid #c7d7f9;
  border-radius: 50%;
}
.search-glyph::after {
  content: '';
  position: absolute;
  top: 8px;
  left: 8px;
  width: 5px;
  height: 2px;
  transform: rotate(45deg);
  background: #c7d7f9;
}
input { flex: 1; min-width: 0; border: 0; padding: 6px 0; color: #f1f5ff; background: none; font: inherit; }
input::placeholder { color: #b8c8e6; }
button { padding: 7px 11px; border: 1px solid #e7eeff8f; border-radius: 8px; background: #c7d6f8; color: #19294a; font: inherit; }
button:disabled { opacity: .5; }
</style>
