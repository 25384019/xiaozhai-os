<script setup lang="ts">
// Glass Moments 18-upload. Keep the native picker and the caller's change handler.
defineProps<{ label: string; accept?: string; busy?: boolean; disabled?: boolean }>()
defineEmits<{ change: [event: Event] }>()
</script>

<template>
  <label class="glass-upload">
    <span aria-hidden="true" class="upload-icon">↑</span>
    <span>{{ label }}</span>
    <input type="file" :accept="accept" :disabled="busy || disabled" @change="$emit('change', $event)" />
  </label>
</template>

<style scoped>
.glass-upload {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-height: 34px;
  padding: 4px 10px 4px 5px;
  border: 1px solid #d4e0ff70;
  border-radius: 11px;
  background: linear-gradient(145deg, #c1ceff3d, #829bcc1c);
  box-shadow: inset 0 1px 0 #e9f1ff55, 0 4px 11px #0e1a3544;
  color: #edf4ff;
  font-size: 13px;
}
.upload-icon {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 7px;
  background: linear-gradient(145deg, #eaf2ff, #a8bce7);
  color: #202c4c;
  box-shadow: inset 0 1px 0 #fff;
}
input { position: absolute; inset: 0; width: 100%; opacity: 0; cursor: pointer; }
input:disabled { cursor: wait; }
.glass-upload:focus-within { outline: 2px solid #c5d2ff; outline-offset: 2px; }
</style>
