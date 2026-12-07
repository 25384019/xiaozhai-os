<script setup lang="ts">
import GlassSlider from '@/components/xiaozhai-ui/GlassSlider.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import { onBeforeUnmount, ref, watch } from 'vue'
import { getAccessToken } from '@/api/http'
import { usePlayerStore } from '@/stores/player'

const player = usePlayerStore()
const audioEl = ref<HTMLAudioElement | null>(null)
const currentObjectUrl = ref<string | null>(null)
const loadError = ref<string | null>(null)

function formatTime(sec: number): string {
  if (!Number.isFinite(sec) || sec < 0) return '00:00'
  const mins = Math.floor(sec / 60)
  const secs = Math.floor(sec % 60)
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`
}

function revokeCurrentUrl() {
  if (currentObjectUrl.value) {
    URL.revokeObjectURL(currentObjectUrl.value)
    currentObjectUrl.value = null
  }
}

async function loadTrackSource(trackId: string) {
  loadError.value = null
  revokeCurrentUrl()
  const el = audioEl.value
  if (!el) return

  const token = getAccessToken()
  try {
    const resp = await fetch(`/api/v1/music/tracks/${encodeURIComponent(trackId)}/stream`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {}
    })
    if (!resp.ok) {
      loadError.value = `音频加载失败 (HTTP ${resp.status})`
      player.isPlaying = false
      return
    }
    const blob = await resp.blob()
    const objUrl = URL.createObjectURL(blob)
    currentObjectUrl.value = objUrl
    el.src = objUrl
    el.volume = player.volume
    if (player.isPlaying) {
      await el.play().catch(() => {
        player.isPlaying = false
      })
    }
  } catch {
    loadError.value = '音频流请求异常'
    player.isPlaying = false
  }
}

watch(
  () => player.currentTrack?.trackId,
  (newId) => {
    if (newId) {
      void loadTrackSource(newId)
    } else if (audioEl.value) {
      audioEl.value.pause()
      audioEl.value.removeAttribute('src')
      revokeCurrentUrl()
    }
  }
)

watch(
  () => player.isPlaying,
  (playing) => {
    const el = audioEl.value
    if (!el || !player.currentTrack) return
    if (playing) {
      void el.play().catch(() => {
        player.isPlaying = false
      })
    } else {
      el.pause()
    }
  }
)

watch(
  () => player.volume,
  (vol) => {
    if (audioEl.value) {
      audioEl.value.volume = vol
    }
  }
)

function onTimeUpdate() {
  if (!audioEl.value) return
  player.setProgress(audioEl.value.currentTime, audioEl.value.duration)
}

function onSeek(targetSec: number) {
  if (audioEl.value && Number.isFinite(targetSec)) {
    audioEl.value.currentTime = targetSec
    player.setProgress(targetSec, audioEl.value.duration)
  }
}

function onVolumeInput(volume: number) {
  player.setVolume(volume)
}

function onEnded() {
  // 修复（P0 定点开发 AC-MUSIC-003）：之前只要队列 >1 就无条件跳下一首（取模回绕），
  // 导致 SEQUENCE 模式永远停不下来。改为交给 store 按 playMode 决定：
  // 顺序播到最后一首结束 → 停止；循环模式才回绕。
  player.advanceOnEnded()
}

onBeforeUnmount(() => {
  revokeCurrentUrl()
})
</script>

<template>
  <footer class="global-audio-player">
    <audio
      ref="audioEl"
      preload="metadata"
      @timeupdate="onTimeUpdate"
      @loadedmetadata="onTimeUpdate"
      @ended="onEnded"
    />

    <div class="player-track">
      <div class="track-title">
        {{ player.currentTrack ? player.currentTrack.title : '音乐播放器' }}
      </div>
      <div class="track-meta">
        <span v-if="loadError" class="track-error">{{ loadError }}</span>
        <span v-else-if="player.currentTrack">
          {{ player.currentTrack.artist || '未知艺术家' }}
          <template v-if="player.currentTrack.album"> · {{ player.currentTrack.album }}</template>
        </span>
        <span v-else>暂无正在播放的曲目</span>
      </div>
    </div>

    <div class="player-controls">
      <GlassButton type="button" class="ctrl-btn" :disabled="!player.currentTrack" @click="player.prevTrack">
        上一曲
      </GlassButton>
      <GlassButton type="button" class="ctrl-btn primary" :disabled="!player.currentTrack" @click="player.togglePlay">
        {{ player.isPlaying ? '暂停' : '播放' }}
      </GlassButton>
      <GlassButton type="button" class="ctrl-btn" :disabled="!player.currentTrack" @click="player.nextTrack">
        下一曲
      </GlassButton>
    </div>

    <div class="player-progress">
      <span class="time-label">{{ formatTime(player.currentTime) }}</span>
      <GlassSlider label="播放进度" :max="player.duration || 0" :step="0.5" :value="player.currentTime"
        :display-value="formatTime(player.currentTime)" :disabled="!player.currentTrack" @change="onSeek" />
      <span class="time-label">{{ formatTime(player.duration) }}</span>
    </div>

    <div class="player-volume">
      <span class="time-label">音量</span>
      <GlassSlider label="音量" :max="1" :step="0.05" :value="player.volume" :display-value="Math.round(player.volume * 100) + '%'" @change="onVolumeInput" />
    </div>
  </footer>
</template>

<style scoped>
.global-audio-player {
  display: grid;
  grid-template-columns: minmax(124px, 225px) auto minmax(82px, 1fr) 128px;
  align-items: center;
  gap: 16px;
  min-height: 54px;
  flex: none;
  padding: 0 20px;
  background: linear-gradient(105deg, #2d2c46, #211f37);
  color: #faf6ff;
  border-top: 1px solid #e0d3ff6b;
}

.player-track {
  min-width: 0;
}

.track-title {
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.track-meta {
  font-size: 11px;
  color: #cbc2e4;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.track-error {
  color: #fca5a5;
}

.player-controls {
  display: flex;
  align-items: center;
  gap: 8px;
}

.ctrl-btn {
  padding: 4px 10px;
  border-radius: 6px;
  border: 1px solid #a896db5c;
  background: #3a3455;
  color: #efe7ff;
  font-size: 12px;
  cursor: pointer;
}

.ctrl-btn.primary {
  background: #6f54ba;
  border-color: #6f54ba;
  color: #ffffff;
}

.ctrl-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.player-progress,
.player-volume {
  display: flex;
  align-items: center;
  gap: 8px;
}


.time-label {
  font-size: 11px;
  color: #ddd2ee;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
</style>
