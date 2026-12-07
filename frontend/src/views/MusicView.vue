<script setup lang="ts">
import LoadingRows from '@/components/xiaozhai-ui/LoadingRows.vue'
import PrecisionSegmented from '@/components/xiaozhai-ui/PrecisionSegmented.vue'
import AlbumCarousel from '@/components/xiaozhai-ui/AlbumCarousel.vue'
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassUpload from '@/components/xiaozhai-ui/GlassUpload.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ApiError, http } from '@/api/http'
import type { FileObject, MusicQueueState, MusicTrack } from '@/api/types'
import { usePlayerStore } from '@/stores/player'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import StatusPill from '@/components/biz/StatusPill.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import { fileBaseName, formatDuration } from '@/components/biz/format'
import { useWorkspace } from '@/components/biz/workspace'
import '@/components/biz/biz.css'

const feedback = useFeedback()
const player = usePlayerStore()
const { workspaceId, ensureWorkspace, setWorkspaceId } = useWorkspace()

const tracks = ref<MusicTrack[]>([])
const loading = ref(false)
const uploading = ref(false)
const selectedFile = ref<File | null>(null)
const uploadTitle = ref('')
const uploadArtist = ref('')
const uploadAlbum = ref('')
const workspaceDraft = ref('')
const queueVersion = ref(1)
const restoring = ref(false)
const savingQueue = ref(false)
const syncText = ref('')

let persistTimer: number | null = null
let persistAgain = false
let leaving = false

const playModes = [
  { value: 'SEQUENCE', label: '顺序' },
  { value: 'LOOP', label: '列表循环' },
  { value: 'SINGLE', label: '单曲循环' }
] as const

function setPlayMode(next: typeof player.playMode) {
  player.playMode = next
  schedulePersist()
}

const activeTrackId = computed(() => player.currentTrack?.trackId ?? '')

async function loadTracks() {
  loading.value = true
  try {
    const page = await http.get<{ items: MusicTrack[] }>('/api/v1/music/tracks?limit=100')
    tracks.value = page.items ?? []
  } catch (err) {
    feedback.push('error', `加载曲库失败：${describeError(err)}`)
  } finally {
    loading.value = false
  }
}

function onFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0] ?? null
  selectedFile.value = file
  if (file && !uploadTitle.value) {
    uploadTitle.value = fileBaseName(file.name)
  }
}

async function uploadTrack() {
  if (uploading.value) return
  const file = selectedFile.value
  if (!file) {
    feedback.push('info', '请先选择音频文件')
    return
  }
  uploading.value = true
  try {
    await ensureWorkspace()
    const form = new FormData()
    if (workspaceId.value) {
      form.append('workspaceId', workspaceId.value)
    }
    form.append('file', file)
    const stored = await http.post<FileObject>('/api/v1/files/upload', form)
    if (stored.workspaceId) {
      setWorkspaceId(stored.workspaceId)
      workspaceDraft.value = stored.workspaceId
    }
    const track = await http.post<MusicTrack>('/api/v1/music/tracks', {
      fileId: stored.fileId,
      title: uploadTitle.value.trim() || fileBaseName(stored.displayName),
      artist: uploadArtist.value.trim() || undefined,
      album: uploadAlbum.value.trim() || undefined
    })
    tracks.value = [track, ...tracks.value]
    selectedFile.value = null
    uploadTitle.value = ''
    uploadArtist.value = ''
    uploadAlbum.value = ''
    feedback.push('ok', `已导入音频《${track.title}》`)
  } catch (err) {
    feedback.push('error', `导入音频失败：${describeError(err)}`)
  } finally {
    uploading.value = false
  }
}

function saveWorkspaceId() {
  if (!workspaceDraft.value.trim()) {
    feedback.push('info', '请填写工作区 ID（形如 fws_xxx）')
    return
  }
  setWorkspaceId(workspaceDraft.value)
  feedback.push('ok', '工作区 ID 已保存')
}

function playTrackAt(track: MusicTrack) {
  const index = tracks.value.findIndex((item) => item.trackId === track.trackId)
  player.setQueue(tracks.value, index >= 0 ? index : 0)
  player.playTrack(track)
  feedback.push('info', `正在播放《${track.title}》（切换页面不会中断）`)
  schedulePersist()
}

function playAll() {
  if (tracks.value.length === 0) {
    feedback.push('info', '曲库为空，请先上传音频')
    return
  }
  player.setQueue(tracks.value, 0)
  player.playTrack(tracks.value[0])
  schedulePersist()
}

async function persistQueue() {
  if (player.queue.length === 0 || restoring.value) return
  if (savingQueue.value) {
    persistAgain = true
    return
  }
  savingQueue.value = true
  try {
    const trackIds = player.queue.map((item) => item.trackId)
    const state = await http.put<MusicQueueState>('/api/v1/music/queue', {
      deviceId: player.deviceId,
      trackIds,
      currentIndex: player.currentIndex,
      positionSec: player.currentTime,
      volume: player.volume,
      playMode: player.playMode,
      expectedVersion: queueVersion.value
    })
    queueVersion.value = state.version
    syncText.value = `队列已同步 · v${state.version}`
  } catch (err) {
    if (err instanceof ApiError && (err.status === 409 || err.code === 'VERSION_CONFLICT')) {
      persistAgain = false
      feedback.push('error', '队列版本冲突：已刷新服务端版本，请再次操作')
      await refreshQueueVersion()
    } else {
      feedback.push('error', `同步队列失败：${describeError(err)}`)
    }
  } finally {
    savingQueue.value = false
    if (persistAgain) {
      persistAgain = false
      if (leaving) void persistQueue()
      else schedulePersist()
    }
  }
}

function schedulePersist() {
  if (restoring.value) return
  if (savingQueue.value) {
    persistAgain = true
    return
  }
  if (persistTimer !== null) {
    window.clearTimeout(persistTimer)
  }
  persistTimer = window.setTimeout(() => {
    persistTimer = null
    void persistQueue()
  }, 1200)
}

async function refreshQueueVersion() {
  try {
    const state = await http.get<MusicQueueState>(
      `/api/v1/music/queue?deviceId=${encodeURIComponent(player.deviceId)}`
    )
    queueVersion.value = state.version
  } catch {
    // 队列不存在时保持当前版本
  }
}

async function restoreQueue() {
  if (restoring.value || savingQueue.value) return
  restoring.value = true
  try {
    const state = await http.get<MusicQueueState>(
      `/api/v1/music/queue?deviceId=${encodeURIComponent(player.deviceId)}`
    )
    queueVersion.value = state.version
    const byId = new Map(tracks.value.map((track) => [track.trackId, track]))
    const restored = state.trackIds
      .map((trackId) => byId.get(trackId))
      .filter((track): track is MusicTrack => Boolean(track))
    if (restored.length > 0) {
      const startIndex = Math.max(0, Math.min(state.currentIndex, restored.length - 1))
      player.setQueue(restored, startIndex)
      if (typeof state.volume === 'number') {
        player.setVolume(state.volume)
      }
      // 修复（P0 定点开发 AC-MUSIC-003）：同步服务端 playMode 到播放器，
      // 否则 SEQUENCE 队列播完最后一首仍会回绕、永远停不下来。
      if (state.playMode === 'SEQUENCE' || state.playMode === 'LOOP' || state.playMode === 'SINGLE') {
        player.playMode = state.playMode
      }
      syncText.value = `已恢复队列 v${state.version}（${restored.length} 首 · ${state.playMode ?? 'SEQUENCE'}）`
    } else {
      syncText.value = `服务端队列 v${state.version} 暂无可播放曲目`
    }
  } catch (err) {
    feedback.push('info', `当前设备还没有可恢复的播放队列：${describeError(err)}`)
  } finally {
    restoring.value = false
  }
}

watch(
  () => [player.currentIndex, activeTrackId.value] as const,
  () => {
    if (player.queue.length > 0) {
      schedulePersist()
    }
  }
)

onMounted(async () => {
  await loadTracks()
  await ensureWorkspace()
  workspaceDraft.value = workspaceId.value
  // 先同步一次服务端队列版本，避免首次 PUT 的 expectedVersion 失配
  await refreshQueueVersion()
})

onBeforeUnmount(() => {
  leaving = true
  if (persistTimer !== null) {
    window.clearTimeout(persistTimer)
    persistTimer = null
    void persistQueue()
  }
})
</script>

<template>
  <div class="xz-page">
    <PageHeader title="音乐中心" description="浏览曲目和歌单。">
      <div class="xz-row">
        <GlassButton type="button" class="xz-btn primary" @click="playAll">播放全部</GlassButton>
        <GlassButton type="button" class="xz-btn" :disabled="savingQueue" @click="persistQueue">
          {{ savingQueue ? '同步中…' : '保存队列' }}
        </GlassButton>
        <GlassButton type="button" class="xz-btn" :disabled="restoring" @click="restoreQueue">
          {{ restoring ? '恢复中…' : '恢复队列' }}
        </GlassButton>
        <GlassRefresh type="button" class="xz-btn" :busy="loading" @click="loadTracks">
          {{ loading ? '刷新中…' : '刷新曲库' }}
        </GlassRefresh>
      </div>
    </PageHeader>

    <AlbumCarousel :tracks="tracks" :playing-id="activeTrackId" @play="playTrackAt" />

    <GlassPanel class="xz-panel">
      <div class="xz-panel-title">
        <span>上传音频</span>
      </div>
      <div class="upload-grid">
        <div class="xz-label">
          <span>音频文件</span>
          <GlassUpload label="选择音频文件" accept="audio/*" @change="onFileChange" />
        </div>
        <label class="xz-label">
          <span>标题</span>
          <input v-model="uploadTitle" class="xz-input" type="text" placeholder="默认取文件名" />
        </label>
        <label class="xz-label">
          <span>艺术家</span>
          <input v-model="uploadArtist" class="xz-input" type="text" placeholder="可空" />
        </label>
        <label class="xz-label">
          <span>专辑</span>
          <input v-model="uploadAlbum" class="xz-input" type="text" placeholder="可空" />
        </label>
        <GlassButton type="button" class="xz-btn primary" :disabled="uploading" @click="uploadTrack">
          {{ uploading ? '上传中…' : '上传并导入' }}
        </GlassButton>
      </div>

      <div v-if="!workspaceId" class="workspace-box">
        <div class="xz-msg info">
          未探测到工作区 ID（账号下还没有文件时无法自动获取）。种子账号可填写
          <span class="xz-mono">fws_alice_default</span> / <span class="xz-mono">fws_bob_default</span>。
        </div>
        <div class="xz-row">
          <input v-model="workspaceDraft" class="xz-input" type="text" placeholder="fws_xxx" />
          <GlassButton type="button" class="xz-btn" @click="saveWorkspaceId">保存工作区 ID</GlassButton>
        </div>
      </div>

      <div v-if="syncText" class="sync-text" role="status">{{ syncText }}</div>
    </GlassPanel>

    <div class="xz-split music-split">
      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>曲库</span>
          <small>{{ tracks.length }} 首</small>
        </div>
        <LoadingRows v-if="loading && tracks.length === 0" label="正在加载曲目" />
        <div v-else-if="tracks.length === 0" class="xz-empty">暂无曲目</div>
        <table v-else class="xz-table">
          <thead>
            <tr>
              <th>标题</th>
              <th>时长</th>
              <th>状态</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="track in tracks"
              :key="track.trackId"
              :class="{ active: track.trackId === activeTrackId }"
            >
              <td>
                <div class="track-title">{{ track.title }}</div>
                <div class="track-meta">
                  {{ track.artist || '未知艺术家' }}<template v-if="track.album"> · {{ track.album }}</template>
                </div>
              </td>
              <td>{{ track.durationSec ? formatDuration(track.durationSec) : '--:--' }}</td>
              <td><StatusPill :status="track.status" /></td>
              <td>
                <GlassButton type="button" class="xz-btn small primary" @click="playTrackAt(track)">
                  {{ track.trackId === activeTrackId && player.isPlaying ? '正在播放' : '播放' }}
                </GlassButton>
              </td>
            </tr>
          </tbody>
        </table>
      </GlassPanel>

      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>当前播放队列</span>
          <small>{{ player.queue.length }} 首</small>
        </div>

        <PrecisionSegmented
          :model-value="player.playMode"
          :options="playModes"
          label="播放模式"
          @update:model-value="setPlayMode"
        />

        <div class="now-playing">
          <div class="now-title">{{ player.currentTrack?.title || '未在播放' }}</div>
          <div class="now-meta">
            {{ player.currentTrack ? player.currentTrack.artist || '未知艺术家' : '点击左侧「播放」开始' }}
          </div>
          <div class="now-controls">
            <GlassButton type="button" class="xz-btn small" :disabled="!player.currentTrack" @click="player.prevTrack">
              上一曲
            </GlassButton>
            <GlassButton
              type="button"
              class="xz-btn small primary"
              :disabled="!player.currentTrack"
              @click="player.togglePlay"
            >
              {{ player.isPlaying ? '暂停' : '播放' }}
            </GlassButton>
            <GlassButton type="button" class="xz-btn small" :disabled="!player.currentTrack" @click="player.nextTrack">
              下一曲
            </GlassButton>
          </div>
        </div>

        <div class="queue-list">
          <div v-if="player.queue.length === 0" class="xz-empty">队列为空</div>
          <ol v-else>
            <li
              v-for="(item, index) in player.queue"
              :key="`${item.trackId}-${index}`"
              :class="{ active: index === player.currentIndex }"
            >
              <span class="queue-index">{{ index + 1 }}</span>
              <span class="queue-title">{{ item.title }}</span>
              <span class="queue-artist">{{ item.artist || '未知艺术家' }}</span>
            </li>
          </ol>
        </div>
      </GlassPanel>
    </div>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.upload-grid {
  display: grid;
  grid-template-columns: 220px 180px 140px 140px auto;
  gap: 10px;
  align-items: end;
}

@media (max-width: 1200px) {
  .upload-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.workspace-box {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.sync-text {
  margin-top: 10px;
  font-size: 11px;
  color: #b8c5e3;
}

.music-split.xz-split {
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr);
}

.track-title {
  font-size: 13px;
  font-weight: 600;
  color: #f0f3ff;
}

.track-meta {
  margin-top: 2px;
  font-size: 11px;
  color: #b8c5e3;
}

.now-playing {
  padding: 12px;
  border: 1px solid #b1c5f03b;
  border-radius: 8px;
  background: #192943;
  margin-bottom: 12px;
}

.now-title {
  font-size: 14px;
  font-weight: 700;
  color: #f0f3ff;
}

.now-meta {
  margin-top: 2px;
  font-size: 11px;
  color: #b8c5e3;
}

.now-controls {
  margin-top: 10px;
  display: flex;
  gap: 8px;
}

.queue-list ol {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
  max-height: 320px;
  overflow-y: auto;
}

.queue-list li {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 9px;
  border-radius: 6px;
  font-size: 12px;
}

.queue-list li.active {
  background: #354369;
  color: #c7d6ff;
  font-weight: 600;
}

.queue-index {
  width: 18px;
  color: #afbdd9;
  font-size: 11px;
  text-align: right;
}

.queue-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.queue-artist {
  font-size: 11px;
  color: #afbdd9;
}
</style>
