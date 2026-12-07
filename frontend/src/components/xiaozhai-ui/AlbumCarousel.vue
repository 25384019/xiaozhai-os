<script setup lang="ts">
// Kites Motion 454468, 3D album carousel. Only explicit play commands change audio.
import { computed, ref, watch } from 'vue'
import { readFileContent } from '@/api/fileContent'
import type { MusicTrack } from '@/api/types'
import GlassButton from './GlassButton.vue'

const props = defineProps<{ tracks: MusicTrack[]; playingId: string }>()
const emit = defineEmits<{ play: [track: MusicTrack] }>()
const index = ref(0)
const selected = computed(() => props.tracks[index.value])
const cover = ref('')
const cards = computed(() => {
  const total = props.tracks.length
  if (total < 2) return selected.value ? [{ track: selected.value, offset: 0 }] : []
  const offsets = total > 2 ? [-1, 0, 1] : index.value === 0 ? [0, 1] : [-1, 0]
  return offsets.map(offset => ({ track: props.tracks[(index.value + offset + total) % total], offset }))
})

function step(offset: number) {
  const total = props.tracks.length
  if (total) index.value = (index.value + offset + total) % total
}

watch(() => [props.tracks, props.playingId] as const, () => {
  const current = props.tracks.findIndex(track => track.trackId === props.playingId)
  if (current >= 0) index.value = current
  else if (index.value >= props.tracks.length) index.value = 0
}, { immediate: true })

watch(() => selected.value?.coverFileId, async (fileId, _, onCleanup) => {
  cover.value = ''
  if (!fileId) return
  const controller = new AbortController()
  let objectUrl: string | undefined
  onCleanup(() => {
    controller.abort()
    if (objectUrl) URL.revokeObjectURL(objectUrl)
  })
  try {
    const response = await readFileContent(fileId, controller.signal)
    const blob = await response.blob()
    if (controller.signal.aborted || !/^image\/(?:png|jpe?g|webp|gif|avif)$/i.test(blob.type)) return
    objectUrl = URL.createObjectURL(blob)
    cover.value = objectUrl
  } catch {
    // The jacket remains usable when artwork is missing or inaccessible.
  }
}, { immediate: true })
</script>

<template>
  <section v-if="selected" class="album-browser" aria-label="曲目轮播">
    <div class="album-stage" @keydown.left.prevent="step(-1)" @keydown.right.prevent="step(1)">
      <button
        v-for="{ track, offset } in cards"
        :key="track.trackId"
        type="button"
        class="record-jacket"
        :class="{ centered: offset === 0 }"
        :style="{ '--album-offset': offset }"
        :aria-label="offset === 0 ? '播放' + track.title : '查看' + track.title"
        @click="offset === 0 ? emit('play', track) : step(offset)"
      >
        <img v-if="offset === 0 && cover" :src="cover" alt="" />
        <template v-else><span aria-hidden="true">◉</span><strong>{{ track.album || track.title }}</strong></template>
      </button>
    </div>
    <div class="album-navigation">
      <GlassButton class="xz-btn" aria-label="上一张唱片" :disabled="tracks.length < 2" @click="step(-1)">←</GlassButton>
      <div aria-live="polite"><strong>{{ selected.title }}</strong><span>{{ selected.artist || '未知艺术家' }}</span></div>
      <GlassButton class="xz-btn" aria-label="下一张唱片" :disabled="tracks.length < 2" @click="step(1)">→</GlassButton>
    </div>
  </section>
</template>

<style scoped>
.album-browser {
  display: grid;
  min-width: 0;
  padding: 16px 18px 13px;
  border: 1px solid var(--xz-ui-line);
  border-radius: 18px;
  background: radial-gradient(ellipse at 50% 18%, #9f94da49, transparent 65%), #15223bbc;
  box-shadow: inset 0 1px #e6e4ff31, var(--xz-ui-shadow);
}
.album-stage { position: relative; min-height: 172px; perspective: 750px; overflow: hidden; }
.record-jacket {
  position: absolute;
  inset: 4px auto auto calc(50% - 72px);
  display: grid;
  align-content: center;
  justify-items: center;
  width: 144px;
  height: 144px;
  padding: 8px;
  gap: 9px;
  overflow: hidden;
  border: 1px solid #d9dbff7e;
  border-radius: 15px;
  background: radial-gradient(circle at 30% 12%,#a48ad580,transparent 66%),linear-gradient(145deg,#414963,#1b2744);
  box-shadow: inset 0 1px #fff5, 0 10px 24px #0b10268f;
  color: #f1ecff;
  opacity: .69;
  transform: translateX(calc(var(--album-offset) * 105px)) rotateY(calc(var(--album-offset) * -39deg)) scale(.88);
  transition: transform 320ms var(--xz-motion-enter), opacity 220ms var(--xz-motion-enter);
  cursor: pointer;
}
.record-jacket.centered { z-index: 2; opacity: 1; transform: translateX(0); }
.record-jacket > img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.record-jacket > span { color: #ded5ff; font-size: 48px; line-height: 1; }
.record-jacket strong { max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.album-navigation { display: grid; grid-template-columns: 32px minmax(0,1fr) 32px; align-items: center; gap: 10px; justify-self: center; max-width: 390px; width: 100%; text-align: center; }
.album-navigation strong, .album-navigation span { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.album-navigation span { margin-top: 3px; color: var(--xz-ui-muted); font-size: 12px; }
@media (prefers-reduced-motion: reduce) {
  .record-jacket { transform: translateX(calc(var(--album-offset) * 152px)); transition: none; }
}
</style>
