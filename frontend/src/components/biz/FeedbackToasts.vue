<script setup lang="ts">
import type { FeedbackItem } from './useFeedback'

defineProps<{ items: FeedbackItem[] }>()
defineEmits<{ (event: 'dismiss', id: number): void }>()
</script>

<template>
  <div v-if="items.length" class="xz-toast-wrap">
    <div v-for="item in items" :key="item.id" class="xz-toast" :class="item.kind">
      <span>{{ item.text }}</span>
      <button type="button" title="关闭" @click="$emit('dismiss', item.id)">×</button>
    </div>
  </div>
</template>
