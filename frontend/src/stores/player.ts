import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import type { MusicTrack } from '@/api/types'

export const usePlayerStore = defineStore('player', () => {
  const deviceId = ref<string>('web-default')
  const queue = ref<MusicTrack[]>([])
  const currentIndex = ref<number>(0)
  const isPlaying = ref<boolean>(false)
  const currentTime = ref<number>(0)
  const duration = ref<number>(0)
  const volume = ref<number>(0.8)
  const version = ref<number>(1)
  /**
   * 播放模式（与后端 music_queue_state.play_mode 对齐）：
   * - SEQUENCE：顺序播放，**播到最后一首即停止**（验收 AC-MUSIC-003 要求）
   * - LOOP：列表循环（播完最后一首回到第一首）
   * - SINGLE：单曲循环
   * 之前没有这个字段，onEnded 只要队列 >1 就无条件跳下一首（取模回绕），
   * 导致 SEQUENCE 永远停不下来。这里补上真正的模式语义。
   */
  const playMode = ref<'SEQUENCE' | 'LOOP' | 'SINGLE'>('SEQUENCE')

  const currentTrack = computed<MusicTrack | null>(() => {
    if (queue.value.length === 0) return null
    return queue.value[currentIndex.value] ?? null
  })

  function setQueue(tracks: MusicTrack[], startIndex = 0) {
    queue.value = tracks
    currentIndex.value = Math.max(0, Math.min(startIndex, Math.max(0, tracks.length - 1)))
    currentTime.value = 0
  }

  function playTrack(track: MusicTrack) {
    const existingIdx = queue.value.findIndex((t) => t.trackId === track.trackId)
    if (existingIdx >= 0) {
      currentIndex.value = existingIdx
    } else {
      queue.value.push(track)
      currentIndex.value = queue.value.length - 1
    }
    isPlaying.value = true
  }

  function togglePlay() {
    if (!currentTrack.value) return
    isPlaying.value = !isPlaying.value
  }

  function nextTrack() {
    if (queue.value.length === 0) return
    currentIndex.value = (currentIndex.value + 1) % queue.value.length
    currentTime.value = 0
    isPlaying.value = true
  }

  function prevTrack() {
    if (queue.value.length === 0) return
    currentIndex.value = (currentIndex.value - 1 + queue.value.length) % queue.value.length
    currentTime.value = 0
    isPlaying.value = true
  }

  /**
   * 播放到当前曲目结尾时调用。按 playMode 决定下一步：
   * - SEQUENCE：还有下一首就前进；已是最后一首则停止（不回绕）
   * - LOOP：前进到下一首，最后一首回绕到第一首
   * - SINGLE：单曲循环（当前曲重播）
   * @returns true 表示已自动推进到下一首/重播，false 表示队列播放结束（应停止）
   */
  function advanceOnEnded(): boolean {
    if (queue.value.length === 0) return false
    if (playMode.value === 'SINGLE') {
      currentTime.value = 0
      isPlaying.value = true
      return true
    }
    const isLast = currentIndex.value >= queue.value.length - 1
    if (isLast) {
      if (playMode.value === 'LOOP') {
        currentIndex.value = 0
        currentTime.value = 0
        isPlaying.value = true
        return true
      }
      // SEQUENCE：最后一首播完 → 停止
      isPlaying.value = false
      return false
    }
    currentIndex.value += 1
    currentTime.value = 0
    isPlaying.value = true
    return true
  }

  function setVolume(val: number) {
    volume.value = Math.max(0, Math.min(1, val))
  }

  function setProgress(sec: number, totalSec?: number) {
    currentTime.value = Math.max(0, sec)
    if (totalSec !== undefined && !Number.isNaN(totalSec) && Number.isFinite(totalSec)) {
      duration.value = Math.max(0, totalSec)
    }
  }

  return {
    deviceId,
    queue,
    currentIndex,
    currentTrack,
    isPlaying,
    currentTime,
    duration,
    volume,
    version,
    playMode,
    setQueue,
    playTrack,
    togglePlay,
    nextTrack,
    prevTrack,
    advanceOnEnded,
    setVolume,
    setProgress
  }
})
