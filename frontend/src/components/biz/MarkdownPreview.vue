<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { renderMarkdown } from './markdownRender'
import { highlightCode, peekHighlight } from './shiki'
import { getAccessToken } from '@/api/http'

/**
 * Markdown 预览（KB 预览 / 聊天消息 / 引用片段共用）。
 *
 * - 数学公式：KaTeX（trust=false），支持 $...$ 与 $$...$$；
 * - 代码高亮：Shiki 双主题 + 缓存；流式输出时只处理内容稳定的代码块；
 * - 站内图片：/api/ 路径需要 Bearer，渲染后再用鉴权请求换成 blob URL；
 * - 渲染走 v-html，但所有用户输入都在 markdownRender 里先转义，不直通原始 HTML。
 */
const props = withDefaults(
  defineProps<{
    markdown: string
    /** 流式输出中：跳过未闭合代码块的高亮，避免每来一个字符都重算 */
    streaming?: boolean
  }>(),
  { streaming: false }
)

const rootEl = ref<HTMLElement | null>(null)
/**
 * 真正参与渲染的文本。
 * 流式输出时 ChatView 每 20ms 追加 2 个字符，如果每次都整体重解析 Markdown，
 * 长回答会做几十次 O(n) 解析。这里对流式输入做 ~80ms 的尾随节流，
 * 文本稳定（streaming=false）时立即同步，保证最终结果一致。
 */
const renderSource = ref(props.markdown)
let streamTimer: number | null = null

function scheduleStreamRender(): void {
  if (streamTimer !== null) return
  streamTimer = window.setTimeout(() => {
    streamTimer = null
    renderSource.value = props.markdown
  }, 80)
}

watch(
  () => props.markdown,
  (next) => {
    if (!props.streaming) {
      if (streamTimer !== null) {
        window.clearTimeout(streamTimer)
        streamTimer = null
      }
      renderSource.value = next
      return
    }
    scheduleStreamRender()
  }
)

watch(
  () => props.streaming,
  (streaming) => {
    if (!streaming) {
      if (streamTimer !== null) {
        window.clearTimeout(streamTimer)
        streamTimer = null
      }
      renderSource.value = props.markdown
    }
  }
)

const rendered = computed(() => renderMarkdown(renderSource.value))
const html = computed(() => rendered.value.html)

let enhanceToken = 0
const imageObjectUrls = new Map<string, string>()

async function loadAuthImage(src: string): Promise<string | null> {
  const cached = imageObjectUrls.get(src)
  if (cached) return cached
  try {
    const token = getAccessToken()
    const response = await fetch(src, {
      headers: token ? { Authorization: `Bearer ${token}` } : {}
    })
    if (!response.ok) return null
    const blob = await response.blob()
    const objectUrl = URL.createObjectURL(blob)
    imageObjectUrls.set(src, objectUrl)
    return objectUrl
  } catch {
    return null
  }
}

async function hydrateImages(root: HTMLElement, token: number): Promise<void> {
  const images = Array.from(root.querySelectorAll<HTMLImageElement>('img[data-auth-src]'))
  for (const image of images) {
    const src = image.dataset.authSrc
    if (!src) continue
    const cached = imageObjectUrls.get(src)
    if (cached) {
      image.src = cached
      continue
    }
    const objectUrl = await loadAuthImage(src)
    if (token !== enhanceToken || !objectUrl || !image.isConnected) continue
    image.src = objectUrl
  }
}

/**
 * 渲染后增量补全：只处理「还没高亮」且内容稳定的代码块。
 * 缓存命中时是同步替换，所以流式输出中重复渲染同一段代码不会触发 Shiki 解析。
 */
async function enhance(): Promise<void> {
  const root = rootEl.value
  if (!root) return
  const token = ++enhanceToken
  const blocks = new Map(rendered.value.codes.map((block) => [block.key, block]))

  const nodes = Array.from(root.querySelectorAll<HTMLElement>('pre.md-code[data-code-key]'))
  for (const node of nodes) {
    const key = node.dataset.codeKey ?? ''
    const block = blocks.get(key)
    if (!block) continue
    if (block.open && props.streaming) continue

    const cached = peekHighlight(block.lang, block.code)
    if (cached) {
      node.innerHTML = cached
      continue
    }

    const highlighted = await highlightCode(block.lang, block.code)
    if (token !== enhanceToken) return
    const current = root.querySelector<HTMLElement>(`pre.md-code[data-code-key="${key}"]`)
    if (current) current.innerHTML = highlighted
  }

  await hydrateImages(root, token)
}

watch(
  [html, () => props.streaming],
  () => {
    void nextTick().then(enhance)
  },
  { immediate: true }
)

onBeforeUnmount(() => {
  enhanceToken += 1
  if (streamTimer !== null) {
    window.clearTimeout(streamTimer)
    streamTimer = null
  }
  imageObjectUrls.forEach((url) => URL.revokeObjectURL(url))
  imageObjectUrls.clear()
})
</script>

<template>
  <div ref="rootEl" class="md-preview" v-html="html" />
</template>

<style scoped>
.md-preview {
  font-size: 14px;
  line-height: 1.78;
  color: var(--ink, #17252d);
  word-break: break-word;
}

.md-preview :deep(h1),
.md-preview :deep(h2),
.md-preview :deep(h3),
.md-preview :deep(h4),
.md-preview :deep(h5),
.md-preview :deep(h6) {
  margin: 14px 0 8px;
  line-height: 1.4;
}

.md-preview :deep(h1) {
  font-size: 20px;
}

.md-preview :deep(h2) {
  font-size: 17px;
}

.md-preview :deep(h3) {
  font-size: 15px;
}

.md-preview :deep(p) {
  margin: 8px 0;
}

.md-preview :deep(ul),
.md-preview :deep(ol) {
  margin: 8px 0;
  padding-left: 22px;
}

.md-preview :deep(li) {
  margin: 3px 0;
}

.md-preview :deep(code) {
  background: var(--inset, #e8f0f3);
  color: var(--ink, #17252d);
  border-radius: 5px;
  padding: 1px 6px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12.5px;
}

.md-preview :deep(pre) {
  background: var(--deep, #182a32);
  color: #e2edf0;
  border-radius: 10px;
  padding: 12px 14px;
  overflow-x: auto;
}

.md-preview :deep(pre code) {
  background: transparent;
  color: inherit;
  padding: 0;
}

.md-preview :deep(pre.shiki) {
  background: var(--deep, #182a32) !important;
  border-radius: 10px;
  padding: 12px 14px;
  overflow-x: auto;
  margin: 10px 0;
}

.md-preview :deep(blockquote) {
  margin: 8px 0;
  padding: 7px 12px;
  border-left: 3px solid var(--accent-line, #42909c);
  background: var(--soft, rgba(255, 255, 255, 0.45));
  color: var(--secondary, #40545d);
  border-radius: 0 8px 8px 0;
}

.md-preview :deep(blockquote p) {
  margin: 0;
}

.md-preview :deep(a) {
  color: var(--accent-ink, #215b67);
}

.md-preview :deep(hr) {
  border: none;
  border-top: 1px solid var(--line, rgba(62, 91, 105, 0.14));
  margin: 14px 0;
}

.md-preview :deep(.md-table-wrap) {
  overflow-x: auto;
  margin: 10px 0;
}

.md-preview :deep(.md-table) {
  border-collapse: collapse;
  width: 100%;
  font-size: 12.5px;
}

.md-preview :deep(.md-table th),
.md-preview :deep(.md-table td) {
  border: 1px solid var(--line, rgba(62, 91, 105, 0.18));
  padding: 5px 9px;
  text-align: left;
  vertical-align: top;
}

.md-preview :deep(.md-table th) {
  background: var(--inset, #e8f0f3);
  font-weight: 650;
}

.md-preview :deep(.md-math-block) {
  margin: 10px 0;
  padding: 6px 4px;
  overflow-x: auto;
  text-align: center;
}

.md-preview :deep(.md-image) {
  max-width: 100%;
  border-radius: 8px;
  vertical-align: middle;
}

.md-preview :deep(.md-tex-fallback) {
  color: var(--danger, #a33142);
}
</style>

<style>
/* Shiki 双主题：高亮产物带 --shiki-light / --shiki-dark 两套 CSS 变量，
   由 data-xz-theme 决定取哪一套，切换主题无需重新高亮。 */
.md-preview .shiki span {
  color: var(--shiki-light);
}

html[data-xz-theme='dark'] .md-preview .shiki span {
  color: var(--shiki-dark);
}

.md-preview .shiki code {
  background: transparent;
}
</style>
