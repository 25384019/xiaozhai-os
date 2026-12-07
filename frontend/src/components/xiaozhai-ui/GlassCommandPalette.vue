<script setup lang="ts">
// XiaoZhai UI Glass Moments 25-command-palette, with real workspace routes.
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'

export interface WorkspaceCommand { path: string; label: string; glyph: string; group: string }
const props = defineProps<{ items: WorkspaceCommand[] }>()
const emit = defineEmits<{ navigate: [path: string] }>()
const dialog = ref<HTMLDialogElement>()
const query = ref('')
const selected = ref(0)
const results = computed(() => {
  const term = query.value.trim().toLocaleLowerCase()
  return props.items.filter(item => !term || `${item.label} ${item.path} ${item.group}`.toLocaleLowerCase().includes(term))
})

watch(results, () => { selected.value = 0 })

function open() {
  if (document.querySelector('dialog[open]')) return
  query.value = ''
  selected.value = 0
  dialog.value?.showModal()
}

function close() {
  dialog.value?.close()
}

function move(direction: number) {
  const count = results.value.length
  if (!count) return
  selected.value = (selected.value + direction + count) % count
  if (dialog.value) {
    dialog.value.querySelectorAll('.command-results button')[selected.value]?.scrollIntoView({ block: 'nearest' })
  }
}

function choose(item = results.value[selected.value]) {
  if (!item) return
  close()
  emit('navigate', item.path)
}

function shortcut(event: KeyboardEvent) {
  if (!(event.ctrlKey || event.metaKey) || event.key.toLowerCase() !== 'k') return
  event.preventDefault()
  if (dialog.value?.open) close()
  else open()
}

onMounted(() => window.addEventListener('keydown',shortcut))
onBeforeUnmount(() => window.removeEventListener('keydown',shortcut))
defineExpose({ open })
</script>

<template>
  <dialog ref="dialog" class="command-palette" aria-label="搜索工作空间">
    <form role="search" @submit.prevent="choose()">
      <input v-model="query" type="search" aria-label="搜索应用" placeholder="搜索应用…" autofocus
        @keydown.down.prevent="move(1)" @keydown.up.prevent="move(-1)" />
      <button type="button" aria-label="关闭搜索" @click="close">Esc</button>
    </form>
    <div v-if="!results.length" class="no-matches" role="status">没有匹配的应用</div>
    <ul v-else class="command-results">
      <li v-for="(item,index) in results" :key="item.path">
        <button type="button" :aria-current="index === selected" @pointerenter="selected = index" @click="choose(item)">
          <span aria-hidden="true">{{ item.glyph }}</span><strong>{{ item.label }}</strong><small>{{ item.group }}</small>
        </button>
      </li>
    </ul>
  </dialog>
</template>

<style scoped>
.command-palette {
  width: min(530px, calc(100% - 32px));
  margin: 15vh auto auto;
  padding: 12px;
  border: 1px solid var(--border);
  border-radius: 19px;
  background: linear-gradient(150deg, rgba(255, 255, 255, 0.14), transparent), var(--surface);
  color: var(--ink);
  box-shadow: 0 24px 90px rgba(8, 28, 48, 0.28), inset 0 1px 0 rgba(255, 255, 255, 0.25);
  backdrop-filter: blur(28px) saturate(135%);
}
.command-palette::backdrop { background: rgba(10, 25, 38, 0.34); backdrop-filter: blur(5px); }
.command-palette form { display: flex; gap: 9px; padding: 4px 6px 10px; border-bottom: 1px solid var(--line); }
.command-palette input { flex: 1; min-width: 0; padding: 8px 10px; color: var(--ink); border: 0; border-radius: 9px; outline-offset: 2px; background: var(--inset); font: inherit; }
.command-palette button { color: inherit; cursor: pointer; font: inherit; }
.command-palette form button { padding: 4px 10px; background: var(--soft); border: 1px solid var(--border); border-radius: 8px; color: var(--muted); font-size: 11px; }
.command-results { display: grid; gap: 3px; max-height: min(55vh, 450px); overflow: auto; margin: 8px 0 0; padding: 0; list-style: none; }
.command-results button { display: grid; grid-template-columns: 22px 1fr auto; align-items: center; gap: 10px; width: 100%; padding: 9px 10px; border: 1px solid transparent; border-radius: 10px; background: none; text-align: left; }
.command-results button[aria-current='true'] { border-color: var(--accent-line); background: var(--lens); box-shadow: var(--lens-shadow); }
.command-results small, .no-matches { color: var(--muted); }
.no-matches { padding: 18px; text-align: center; }
</style>
