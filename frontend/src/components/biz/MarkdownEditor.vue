<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Crepe } from '@milkdown/crepe'
import '@milkdown/crepe/theme/common/style.css'
import './crepe-theme.css'
import { getAccessToken, http } from '@/api/http'
import type { FileObject } from '@/api/types'

/**
 * Milkdown Crepe 富文本编辑器（KB 文档唯一编辑器）。
 *
 * - v-model 绑定的仍是 Markdown 字符串，后端 kb_revision 契约完全不变；
 * - 支持标题 / 列表 / 引用 / 表格 / 代码块 / 数学公式 / 图片附件 / 斜杠命令 / 撤销重做
 *   （以上均为 Crepe 内置能力，这里只做开关与主题适配）；
 * - 图片附件：上传复用现有 `/api/v1/files/upload`，Markdown 里写稳定的
 *   `/api/v1/files/{id}/content` 路径；由于该接口需要 Bearer，渲染时通过
 *   `proxyDomURL` 换取 blob URL，保证编辑器内能直接看到图。
 */
const props = withDefaults(
  defineProps<{
    modelValue: string
    placeholder?: string
    disabled?: boolean
  }>(),
  { placeholder: '开始写作，输入 / 唤起命令…', disabled: false }
)

const emit = defineEmits<{
  'update:modelValue': [value: string]
  save: []
}>()

const rootEl = ref<HTMLElement | null>(null)
const loading = ref(true)
const failed = ref(false)
const fallbackText = ref(props.modelValue)

let crepe: Crepe | null = null
let lastEmitted = props.modelValue
let applyingExternal = false
/** 初始化 / 外部 setMarkdown 后，Crepe 可能对 Markdown 做规范化（如补尾换行）。
 *  这段时间内的 markdownUpdated 只记录、不回抛，避免把文档误标成「有未保存修改」。 */
let ignoreEmitsUntil = 0
const objectUrls = new Map<string, string>()

function authHeaders(): Record<string, string> {
  const token = getAccessToken()
  return token ? { Authorization: `Bearer ${token}` } : {}
}

/** 上传图片到现有文件空间，返回稳定的站内路径（Markdown 中持久化这一条）。 */
async function uploadImage(file: File): Promise<string> {
  const form = new FormData()
  form.append('file', file)
  const created = await http.post<FileObject>('/api/v1/files/upload', form)
  return `/api/v1/files/${encodeURIComponent(created.fileId)}/content`
}

/** 站内图片需要 Bearer：把路径换成 blob URL 供 <img> 显示。 */
async function proxyImage(url: string): Promise<string> {
  if (!url.startsWith('/api/')) return url
  const cached = objectUrls.get(url)
  if (cached) return cached
  try {
    const response = await fetch(url, { headers: authHeaders() })
    if (!response.ok) return url
    const blob = await response.blob()
    const objectUrl = URL.createObjectURL(blob)
    objectUrls.set(url, objectUrl)
    return objectUrl
  } catch {
    return url
  }
}

function onHostKeydown(event: KeyboardEvent): void {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
    event.preventDefault()
    emit('save')
  }
}

async function createEditor(): Promise<void> {
  if (!rootEl.value) return
  loading.value = true
  failed.value = false
  ignoreEmitsUntil = Date.now() + 800
  try {
    const instance = new Crepe({
      root: rootEl.value,
      defaultValue: props.modelValue || '',
      features: {
        // 不启用 AI 功能：本项目有自己的 Agent 通道，避免在编辑器里伪造模型调用
        [Crepe.Feature.AI]: false,
        // 顶部工具栏（标题级别、加粗、表格、公式、图片等入口）
        [Crepe.Feature.TopBar]: true
      },
      featureConfigs: {
        [Crepe.Feature.Placeholder]: {
          text: props.placeholder,
          mode: 'block'
        },
        [Crepe.Feature.Latex]: {
          katexOptions: {
            trust: false,
            throwOnError: false,
            strict: 'ignore'
          }
        },
        [Crepe.Feature.ImageBlock]: {
          onUpload: uploadImage,
          blockOnUpload: uploadImage,
          inlineOnUpload: uploadImage,
          proxyDomURL: proxyImage
        }
      }
    })

    instance.on((listener) => {
      listener.markdownUpdated((_ctx, markdown) => {
        if (applyingExternal) return
        if (markdown === lastEmitted) return
        if (Date.now() < ignoreEmitsUntil) {
          lastEmitted = markdown
          return
        }
        lastEmitted = markdown
        emit('update:modelValue', markdown)
      })
    })

    await instance.create()
    crepe = instance
    instance.setReadonly(props.disabled)
  } catch (error) {
    console.error('[MarkdownEditor] Crepe 初始化失败，回退为纯文本编辑', error)
    failed.value = true
  } finally {
    loading.value = false
  }
}

watch(
  () => props.modelValue,
  (next) => {
    fallbackText.value = next
    if (!crepe || failed.value) return
    if (next === lastEmitted) return
    // 外部内容变化（切换文档 / 恢复草稿 / 冲突重载）：同步进编辑器
    lastEmitted = next
    applyingExternal = true
    ignoreEmitsUntil = Date.now() + 250
    try {
      crepe.setMarkdown(next)
    } finally {
      applyingExternal = false
    }
  }
)

watch(
  () => props.disabled,
  (next) => {
    crepe?.setReadonly(next)
  }
)

watch(fallbackText, (next) => {
  if (!failed.value) return
  if (next === lastEmitted) return
  lastEmitted = next
  emit('update:modelValue', next)
})

onMounted(() => {
  rootEl.value?.parentElement?.addEventListener('keydown', onHostKeydown)
  void createEditor()
})

onBeforeUnmount(() => {
  rootEl.value?.parentElement?.removeEventListener('keydown', onHostKeydown)
  objectUrls.forEach((url) => URL.revokeObjectURL(url))
  objectUrls.clear()
  const instance = crepe
  crepe = null
  if (instance) {
    void instance.destroy().catch(() => undefined)
  }
})
</script>

<template>
  <div class="xz-milkdown editor-shell" :class="{ 'is-loading': loading }">
    <div v-show="!failed" ref="rootEl" class="editor-root" data-testid="kb-editor-content" />
    <div v-if="loading" class="editor-status" role="status">正在加载编辑器…</div>
    <div v-if="failed" class="editor-fallback">
      <p class="editor-fallback-tip" role="status">
        富文本编辑器加载失败，已回退为 Markdown 纯文本编辑（内容不会丢失）。
      </p>
      <textarea
        v-model="fallbackText"
        class="xz-textarea"
        rows="18"
        placeholder="Markdown 内容"
        aria-label="Markdown 内容"
      />
    </div>
  </div>
</template>

<style scoped>
.editor-shell {
  position: relative;
  min-height: 380px;
  border: 1px solid var(--line, rgba(62, 91, 105, 0.16));
  border-radius: 10px;
  background: var(--surface, #ffffffc7);
  overflow: hidden;
}

.editor-root {
  min-height: 380px;
  max-height: 620px;
  overflow-y: auto;
}

.editor-status {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  font-size: 12px;
  color: var(--muted);
  background: var(--surface, #ffffffc7);
  pointer-events: none;
}

.editor-fallback {
  padding: 12px 14px;
}

.editor-fallback-tip {
  margin: 0 0 8px;
  font-size: 12px;
  color: var(--warn);
}

.editor-fallback .xz-textarea {
  min-height: 340px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 13px;
}

@media (prefers-reduced-motion: reduce) {
  .editor-shell {
    transition: none;
  }
}
</style>
