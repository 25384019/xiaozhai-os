<script setup lang="ts">
// XiaoZhai UI Glass Moments 25-command-palette.
// 在原有「页面跳转」基础上补齐真实工作项检索：
// 应用 / 笔记 / 文件 / 音乐 / 任务 / 最近项 / 打开 AI。
// 数据优先复用现有后端接口（/workspace/apps、/workspace/recent、/kb/*、/files、/music、/tasks）。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { http } from '@/api/http'
import type { CursorPage } from '@/api/types'

export interface WorkspaceCommand {
  path: string
  label: string
  glyph: string
  group: string
}

const props = defineProps<{ items: WorkspaceCommand[] }>()
const emit = defineEmits<{ open: []; navigate: [path: string] }>()

const search = ref<HTMLElement>()
const trigger = ref<HTMLButtonElement>()
const input = ref<HTMLInputElement>()
const opened = ref(false)
const query = ref('')
const selected = ref(0)
const dynamicItems = ref<WorkspaceCommand[]>([])
const dynamicLoading = ref(false)
let dynamicLoaded = false

/** 静态命令 + 「打开 AI」快捷操作 + 后端检索到的动态条目 */
const allItems = computed<WorkspaceCommand[]>(() => [
  ...props.items,
  ...dynamicItems.value,
  { path: '/chat', label: '打开 AI 对话', glyph: '✦', group: '快捷操作' }
])

const results = computed(() => {
  const term = query.value.trim().toLocaleLowerCase()
  if (!term) return allItems.value
  return allItems.value.filter((item) =>
    `${item.label} ${item.path} ${item.group}`.toLocaleLowerCase().includes(term)
  )
})

interface GroupedEntry {
  item: WorkspaceCommand
  index: number
}

interface GroupedResult {
  name: string
  entries: GroupedEntry[]
}

const groupedResults = computed<GroupedResult[]>(() => {
  const groups = new Map<string, GroupedEntry[]>()
  results.value.forEach((item, index) => {
    const bucket = groups.get(item.group) ?? []
    bucket.push({ item, index })
    groups.set(item.group, bucket)
  })
  return Array.from(groups, ([name, entries]) => ({ name, entries }))
})

watch(results, () => {
  selected.value = 0
})

async function open(): Promise<void> {
  if (opened.value || document.querySelector('dialog[open]')) return
  query.value = ''
  selected.value = 0
  opened.value = true
  emit('open')
  await nextTick()
  if (opened.value) input.value?.focus()
  void loadDynamicSources()
}

function close(restoreFocus = true): void {
  opened.value = false
  if (restoreFocus) trigger.value?.focus()
}

function move(direction: number): void {
  const count = results.value.length
  if (!count) return
  selected.value = (selected.value + direction + count) % count
  scrollSelectedIntoView()
}

function moveTo(index: number): void {
  const count = results.value.length
  if (!count) return
  selected.value = index === -1 ? count - 1 : Math.min(index, count - 1)
  scrollSelectedIntoView()
}

function scrollSelectedIntoView(): void {
  const el = search.value?.querySelector<HTMLElement>(`#command-opt-${selected.value}`)
  el?.scrollIntoView({ block: 'nearest' })
}

function choose(item: WorkspaceCommand | undefined = results.value[selected.value]): void {
  if (!item) return
  close()
  emit('navigate', item.path)
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    move(1)
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    move(-1)
  } else if (event.key === 'Home') {
    event.preventDefault()
    moveTo(0)
  } else if (event.key === 'End') {
    event.preventDefault()
    moveTo(-1)
  }
}

function shortcut(event: KeyboardEvent): void {
  if (!(event.ctrlKey || event.metaKey) || event.key.toLowerCase() !== 'k') return
  event.preventDefault()
  if (opened.value) close()
  else void open()
}

function toggle(): void {
  if (opened.value) close()
  else void open()
}

function onOutsidePointer(event: PointerEvent): void {
  if (opened.value && search.value && !event.composedPath().includes(search.value)) close(false)
}

function onFocusOut(event: FocusEvent): void {
  if (opened.value && event.relatedTarget instanceof Node && !search.value?.contains(event.relatedTarget)) close(false)
}

function onEscape(event: KeyboardEvent): void {
  if (!opened.value) return
  event.preventDefault()
  event.stopPropagation()
  close()
}

/**
 * 首次打开时聚合后端条目。任何单个接口失败都不影响其它分组，也不影响面板本身。
 * 结果缓存在组件生命周期内，避免每次 Ctrl+K 都重复请求。
 */
async function loadDynamicSources(): Promise<void> {
  if (dynamicLoaded || dynamicLoading.value) return
  dynamicLoaded = true
  dynamicLoading.value = true
  const collected: WorkspaceCommand[] = []

  const needs = async (promise: Promise<void>): Promise<void> => {
    try {
      await promise
    } catch {
      // 可选增强：接口不可用时静默跳过该分组
    }
  }

  await Promise.all([
    needs(
      http.get<{ items?: Array<{ appKey: string; displayName: string }> }>('/api/v1/workspace/apps').then((page) => {
        (page.items ?? []).forEach((app) => {
          collected.push({
            path: `/${app.appKey}`,
            label: app.displayName || app.appKey,
            glyph: '▦',
            group: '应用'
          })
        })
      })
    ),
    needs(
      http
        .get<CursorPage<{ appKey: string; lastOpenedAt?: string }>>('/api/v1/workspace/recent?limit=20')
        .then((page) => {
          ;(page.items ?? []).forEach((recent) => {
            collected.push({
              path: `/${recent.appKey}`,
              label: `最近打开 · ${recent.appKey}`,
              glyph: '◷',
              group: '最近项'
            })
          })
        })
    ),
    needs(
      http.get<CursorPage<{ kbId: string; name: string }>>('/api/v1/kb/bases?limit=10').then(async (page) => {
        const bases = (page.items ?? []).slice(0, 5)
        const documents = await Promise.allSettled(
          bases.map((base) =>
            http.get<CursorPage<{ docId: string; title: string }>>(
              `/api/v1/kb/documents?kbId=${encodeURIComponent(base.kbId)}&limit=50`
            )
          )
        )
        documents.forEach((result) => {
          if (result.status !== 'fulfilled') return
          ;(result.value.items ?? []).forEach((doc) => {
            collected.push({
              path: `/kb?docId=${encodeURIComponent(doc.docId)}`,
              label: doc.title,
              glyph: '▤',
              group: '笔记'
            })
          })
        })
      })
    ),
    needs(
      http.get<CursorPage<{ fileId: string; displayName: string }>>('/api/v1/files?limit=60').then((page) => {
        ;(page.items ?? []).forEach((file) => {
          collected.push({ path: '/files', label: file.displayName, glyph: '▱', group: '文件' })
        })
      })
    ),
    needs(
      http.get<{ items?: Array<{ trackId: string; title: string; artist?: string | null }> }>('/api/v1/music/tracks?limit=60').then((page) => {
        ;(page.items ?? []).forEach((track) => {
          collected.push({
            path: '/music',
            label: track.artist ? `${track.title} · ${track.artist}` : track.title,
            glyph: '♫',
            group: '音乐'
          })
        })
      })
    ),
    needs(
      http.get<CursorPage<{ todoId: string; title: string }>>('/api/v1/tasks/todos?limit=60').then((page) => {
        ;(page.items ?? []).forEach((todo) => {
          collected.push({ path: '/tasks', label: todo.title, glyph: '✓', group: '任务' })
        })
      })
    )
  ])

  dynamicItems.value = collected
  dynamicLoading.value = false
}

onMounted(() => {
  window.addEventListener('keydown', shortcut)
  document.addEventListener('pointerdown', onOutsidePointer)
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', shortcut)
  document.removeEventListener('pointerdown', onOutsidePointer)
})
</script>

<template>
  <div ref="search" class="command-search" :class="{ 'is-open': opened }" @focusout="onFocusOut" @keydown.esc="onEscape">
    <div class="command-well">
      <button
        ref="trigger"
        class="command-trigger"
        type="button"
        aria-label="全局搜索"
        aria-keyshortcuts="Control+K Meta+K"
        :aria-expanded="opened"
        aria-controls="command-field"
        title="全局搜索（Ctrl / ⌘ + K）"
        @click="toggle"
      >
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true">
          <circle cx="11" cy="11" r="7" />
          <path d="m20 20-3.5-3.5" />
        </svg>
      </button>
      <form id="command-field" role="search" :inert="!opened" @submit.prevent="choose()">
        <input
          ref="input"
          v-model="query"
          type="search"
          role="combobox"
          aria-label="搜索应用、笔记、文件、音乐、任务"
          aria-autocomplete="list"
          aria-controls="command-list"
          :aria-activedescendant="results.length ? `command-opt-${selected}` : undefined"
          :aria-expanded="results.length > 0"
          placeholder="搜索应用 / 笔记 / 文件 / 音乐 / 任务…"
          @keydown="onKeydown"
        />
        <button type="button" aria-label="关闭搜索" @click="close()">×</button>
      </form>
    </div>

    <section v-if="opened" id="command-panel" class="command-panel" aria-label="全局搜索结果">
      <div v-if="dynamicLoading" class="command-loading" role="status">正在检索工作空间…</div>
      <div v-if="!results.length" class="no-matches" role="status">没有匹配项</div>
      <div v-else id="command-list" class="command-results" role="listbox" aria-label="搜索结果">
        <div v-for="group in groupedResults" :key="group.name" class="command-group">
          <div class="command-group-title" aria-hidden="true">{{ group.name }}</div>
          <button
            v-for="entry in group.entries"
            :id="`command-opt-${entry.index}`"
            :key="`${entry.item.group}-${entry.item.path}-${entry.item.label}`"
            type="button"
            role="option"
            :aria-selected="entry.index === selected"
            :aria-current="entry.index === selected"
            @pointerenter="selected = entry.index"
            @click="choose(entry.item)"
          >
            <span aria-hidden="true">{{ entry.item.glyph }}</span>
            <strong>{{ entry.item.label }}</strong>
            <small>{{ entry.item.group }}</small>
          </button>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.command-search {
  --field-width: clamp(120px, calc(100cqw - 370px), 268px);
  width: calc(36px + var(--field-width));
  flex: none;
}
.command-well {
  display: flex;
  align-items: center;
  width: 36px;
  height: 36px;
  padding: 0 1px;
  border: 1px solid var(--line);
  border-radius: 11px;
  background: var(--soft);
  transition: width 240ms cubic-bezier(.2, .8, .2, 1), background-color 140ms ease, border-color 140ms ease;
}
.is-open .command-well {
  width: 100%;
  background: var(--inset);
  border-color: var(--accent-line);
}
.command-trigger {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  flex: none;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: var(--secondary);
  cursor: pointer;
  transition: background-color 140ms ease, transform 90ms ease;
}
.command-trigger svg { width: 17px; height: 17px; }
.command-trigger[aria-expanded='true'] { color: var(--ink); }
.command-trigger:active { transform: scale(.96); }
.command-search :focus-visible { outline: 2px solid var(--accent-ink); outline-offset: 2px; }
@media (hover: hover) {
  .command-trigger:hover { background: var(--accent-soft); color: var(--ink); }
}
.command-panel {
  position: absolute;
  inset-block-start: calc(100% + 4px);
  inset-inline-end: 18px;
  width: min(420px, calc(100% - 36px));
  padding: 12px;
  border: 1px solid var(--border);
  border-radius: 19px;
  background: linear-gradient(150deg, rgba(255, 255, 255, 0.14), transparent), var(--surface);
  color: var(--ink);
  box-shadow: 0 24px 90px rgba(8, 28, 48, 0.28), inset 0 1px 0 rgba(255, 255, 255, 0.25);
  backdrop-filter: blur(28px) saturate(135%);
}
.command-well form { display: flex; flex: 1; align-items: center; min-width: 0; opacity: 0; visibility: hidden; }
.is-open form { opacity: 1; visibility: visible; transition: opacity 160ms 40ms ease; }
.command-well input { flex: 1; min-width: 0; padding: 5px 4px; color: var(--ink); border: 0; border-radius: 5px; background: transparent; font: inherit; font-size: 13px; }
.command-well input::placeholder { color: var(--muted); }
.command-well form button { flex: none; width: 26px; height: 26px; margin-inline-end: 3px; background: transparent; border: 0; border-radius: 6px; color: var(--secondary); cursor: pointer; font-size: 18px; }
.command-panel button { color: inherit; cursor: pointer; font: inherit; }
.command-loading { padding: 10px 12px 2px; color: var(--muted); font-size: 11px; }
.command-results { display: flex; flex-direction: column; gap: 2px; max-height: min(58vh, 480px); overflow: auto; margin: 8px 0 0; padding: 0; }
.command-group { display: flex; flex-direction: column; gap: 2px; padding-bottom: 4px; }
.command-group-title { padding: 7px 10px 2px; color: var(--muted); font-size: 10.5px; font-weight: 600; letter-spacing: 0.05em; }
.command-results button { display: grid; grid-template-columns: 22px 1fr auto; align-items: center; gap: 10px; width: 100%; padding: 8px 10px; border: 1px solid transparent; border-radius: 10px; background: none; text-align: left; }
.command-results button[aria-selected='true'] { border-color: var(--accent-line); background: var(--lens); box-shadow: var(--lens-shadow); }
.command-results small, .no-matches { color: var(--muted); }
.no-matches { padding: 18px; text-align: center; }
.command-results strong { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-weight: 550; }
@media (prefers-reduced-motion: reduce) {
  .command-well, .is-open form, .command-trigger { transition: none; }
  .command-trigger:active { transform: none; }
}
@container (max-width: 480px) {
  .command-search { width: 36px; }
  .command-search.is-open { width: min(304px, 100%); }
}
</style>
