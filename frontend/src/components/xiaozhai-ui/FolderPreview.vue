<script setup lang="ts">
// Kites Motion 739457: the selected document emerges from a folder.
import { ref, watch } from 'vue'
import type { FileObject } from '@/api/types'
import { readFileContent } from '@/api/fileContent'
import { formatBytes } from '@/components/biz/format'
import GlassButton from './GlassButton.vue'
import GlassThinking from './GlassThinking.vue'

const props = defineProps<{ file: FileObject | undefined; downloading: boolean }>()
defineEmits<{ download: [file: FileObject]; close: [] }>()
const picture = ref('')
const excerpt = ref('')
const excerptLimited = ref(false)
const previewLimit = 96 * 1024
const loading = ref(false)
const error = ref('')

watch(() => props.file, async (file, _, onCleanup) => {
  picture.value = ''
  excerpt.value = ''
  excerptLimited.value = false
  loading.value = false
  error.value = ''
  if (!file || file.status !== 'ACTIVE') return
  const mime = file.mimeType?.split(';')[0] ?? ''
  const isImage = /^image\/(?:png|jpe?g|webp|gif|avif)$/i.test(mime)
  const isText = /^text\/(?:plain|markdown|csv)$/i.test(mime)
  if (!isImage && !isText) return
  const request = new AbortController()
  let objectUrl: string | undefined
  onCleanup(() => {
    request.abort()
    if (objectUrl) URL.revokeObjectURL(objectUrl)
  })
  loading.value = true
  try {
    const response = await readFileContent(file.fileId, request.signal)
    if (isText && response.body) {
      const reader = response.body.getReader()
      const decoder = new TextDecoder()
      let received = 0
      let text = ''
      try {
        while (received < previewLimit && !request.signal.aborted) {
          const chunk = await reader.read()
          if (chunk.done) break
          const kept = chunk.value.subarray(0, previewLimit - received)
          text += decoder.decode(kept, { stream: true })
          received += kept.length
        }
      } finally {
        await reader.cancel().catch(() => undefined)
      }
      if (!request.signal.aborted) {
        excerpt.value = text + decoder.decode()
        excerptLimited.value = file.sizeBytes > received && received >= previewLimit
      }
    } else if (isImage) {
      const blob = await response.blob()
      if (request.signal.aborted) return
      if (!/^image\/(?:png|jpe?g|webp|gif|avif)$/i.test(blob.type)) {
        error.value = '此文件类型请下载查看'
        return
      }
      objectUrl = URL.createObjectURL(blob)
      picture.value = objectUrl
    }
  } catch {
    if (!request.signal.aborted) error.value = '预览加载失败，可下载原文件'
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}, { immediate: true })
</script>

<template>
  <div class="folder-preview">
    <div class="folder-pocket" aria-hidden="true" />
    <Transition name="folder-sheet" mode="out-in">
      <article v-if="file" :key="file.fileId" class="folder-sheet">
        <header><strong>{{ file.displayName }}</strong><GlassButton class="xz-btn small" aria-label="收起文件详情" @click="$emit('close')">×</GlassButton></header>
        <GlassThinking v-if="loading" label="加载预览" />
        <img v-else-if="picture" :src="picture" :alt="file.displayName" />
        <div v-else-if="excerpt">
          <pre class="file-excerpt">{{ excerpt }}</pre>
          <small v-if="excerptLimited">只预览文件开头，下载可查看全文。</small>
        </div>
        <p v-else-if="error" role="status">{{ error }}</p>
        <dl>
          <dt>类型</dt><dd>{{ file.mimeType || '未知' }}</dd>
          <dt>大小</dt><dd>{{ formatBytes(file.sizeBytes) }}</dd>
          <dt>校验值</dt><dd class="checksum">{{ file.sha256 || '—' }}</dd>
        </dl>
        <GlassButton class="xz-btn primary" :disabled="downloading || file.status !== 'ACTIVE'" @click="$emit('download', file)">
          {{ downloading ? '下载中…' : '下载原文件' }}
        </GlassButton>
      </article>
      <p v-else class="folder-hint">选择文件查看详情</p>
    </Transition>
  </div>
</template>

<style scoped>
.folder-preview { position:relative; isolation:isolate; min-width:0; min-height:160px; padding:10px 9px 16px; }
.folder-pocket { position:absolute; z-index:-1; inset:36px 4px 8px; border:1px solid #b5c7fd60; border-radius:9px 16px 16px 16px; background:linear-gradient(155deg,#6178bb,#2c4090); box-shadow:inset 0 1px #fff4,0 8px 20px #0a173c80; }
.folder-pocket::before { content:''; position:absolute; top:-11px; left:0; width:42%; height:16px; background:#5a70aa; border-radius:8px 9px 0 0; }
.folder-sheet { margin:0; min-width:0; padding:11px; border:1px solid #d6e1fe7e; border-radius:11px; background:linear-gradient(140deg,#405478,#263859); box-shadow:0 6px 15px #14234466; overflow-wrap:anywhere; font-size:12px; }
.folder-sheet header { display:flex; justify-content:space-between; align-items:start; gap:8px; }
.folder-sheet img { display:block; width:100%; max-height:180px; object-fit:contain; margin-top:7px; border-radius:7px; background:#14233b; }
.folder-sheet dl { display:grid; grid-template-columns:auto minmax(0,1fr); gap:4px 8px; margin-block:10px; }
.folder-sheet dt { color:#b8c8e5; }
.folder-sheet dd { margin:0; }
.checksum { font-family:monospace; }
.file-excerpt { padding:8px; max-height:155px; overflow:auto; border-radius:8px; background:#121f38; color:#e1e9ff; white-space:pre-wrap; }
.folder-hint { margin:55px auto 0; text-align:center; color:#e0e8ff; font-size:13px; }
.folder-sheet-enter-active,.folder-sheet-leave-active { transition:transform 260ms cubic-bezier(.16,1,.3,1),opacity 180ms ease; }
.folder-sheet-enter-from,.folder-sheet-leave-to { transform:translateY(14px) rotate(-2deg); opacity:0; }
@media (prefers-reduced-motion:reduce) {
  .folder-sheet-enter-from,.folder-sheet-leave-to { transform:none; }
}
</style>
