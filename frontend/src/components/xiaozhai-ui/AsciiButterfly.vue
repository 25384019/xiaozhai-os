<script setup lang="ts">
// Wing paths, luminosity sampling and ASCII palette from ascii-butterfly-signup.html.
import { onBeforeUnmount, onMounted, ref } from 'vue'

const surface = ref<HTMLCanvasElement>()
const paused = ref(false)
const enlarged = ref(false)
const reduced = ref(false)

const width = 672
const height = 560
const cellWidth = 7
const cellHeight = 10
const poseCount = 24
const frames: HTMLCanvasElement[] = []
let context: CanvasRenderingContext2D | null
let observer: ResizeObserver | undefined
let intersection: IntersectionObserver | undefined
let inView = false
let preference: MediaQueryList
let frameId = 0
let phase = 0
let lastTime = 0
let previousPose = -1

function buildFrames() {
  const mask = document.createElement('canvas')
  mask.width = width
  mask.height = height
  const brush = mask.getContext('2d', { willReadFrequently: true })
  if (!brush) return

  const upper = new Path2D('M0 0 C30 -70 88 -164 187 -194 C231 -207 253 -178 240 -135 C229 -87 198 -48 153 -13 C105 22 60 29 0 0Z')
  const lower = new Path2D('M0 4 C67 -17 146 -11 182 26 C210 60 189 114 149 142 C118 165 85 153 60 128 C35 100 18 54 0 4Z')
  const veins = new Path2D('M0 0Q74 -62 217 -174 M0 0Q88 -31 240 -135 M0 0Q92 0 200 -60 M0 0Q50 -92 152 -182 M0 0Q12 -78 65 -126 M0 4Q71 12 184 41 M0 4Q76 43 173 104 M0 4Q42 77 115 150 M0 4Q20 88 61 124')
  const antennae = new Path2D('M-3 -55 Q-9 -88 -40 -111 M3 -55 Q9 -88 40 -111')

  const ink = brush.createLinearGradient(0, 0, 248, -165)
  ink.addColorStop(0, '#eee')
  ink.addColorStop(.32, '#8d8d8d')
  ink.addColorStop(.65, '#d3d3d3')
  ink.addColorStop(1, '#6c6c6c')

  function wing(scale: number) {
    if (!brush) return
    brush.save()
    brush.scale(scale, 1)
    brush.fillStyle = ink
    brush.fill(upper)
    brush.fill(lower)
    brush.save()
    brush.clip(upper)
    for (let i = 0; i < 8; i++) {
      brush.fillStyle = i % 2 ? '#292929' : '#eee'
      brush.beginPath()
      brush.ellipse(61 + i * 20, -99 - i * 7, 11 + i % 3 * 4, 20 + i % 4 * 4, -.8, 0, Math.PI * 2)
      brush.fill()
    }
    brush.restore()
    brush.strokeStyle = '#eee'
    brush.lineWidth = 2
    brush.stroke(upper)
    brush.stroke(lower)
    brush.strokeStyle = '#222'
    brush.lineWidth = 3.5
    brush.stroke(veins)
    brush.restore()
  }

  const chars = ' .:-=+*#%@01X'
  for (let i = 0; i < poseCount; i++) {
    const angle = i / poseCount * Math.PI * 2
    const span = .51 + .49 * (.5 + .5 * Math.cos(angle))
    brush.fillStyle = '#000'
    brush.fillRect(0, 0, width, height)
    brush.save()
    brush.translate(width / 2, height / 2 + 13)
    brush.rotate(.035 * Math.sin(angle))
    wing(span)
    wing(-span)
    brush.fillStyle = '#dedede'
    brush.beginPath()
    brush.ellipse(0, 15, 8, 78, 0, 0, Math.PI * 2)
    brush.fill()
    brush.strokeStyle = '#c8c8c8'
    brush.lineWidth = 2
    brush.stroke(antennae)
    brush.restore()

    const pixels = brush.getImageData(0, 0, width, height).data
    const frame = document.createElement('canvas')
    frame.width = width
    frame.height = height
    const frameContext = frame.getContext('2d')
    if (!frameContext) return
    frameContext.font = '9px monospace'
    frameContext.textAlign = 'center'
    frameContext.textBaseline = 'middle'
    for (let y = 0; y < height; y += cellHeight) {
      for (let x = 0; x < width; x += cellWidth) {
        const level = pixels[((y + 5) * width + x + 3) * 4] / 255
        if (level < .05) continue
        const noise = ((x * 73 + y * 157 + x * y * 11) % 101) / 100
        const index = Math.max(1, Math.min(chars.length - 1, Math.round(level * 10 + noise * 2)))
        frameContext.fillStyle = 'rgba(174, 200, 255, ' + (.24 + level * (.52 + .24 * noise)) + ')'
        frameContext.fillText(chars[index], x + 3.5, y + 5)
      }
    }
    frames.push(frame)
  }
}

function draw(force = false) {
  const canvas = surface.value
  if (!canvas || !context || frames.length === 0) return
  const pose = reduced.value ? 0 : Math.floor(phase * 20) % frames.length
  if (!force && previousPose === pose) return
  previousPose = pose
  const scale = Math.min(canvas.width / width, canvas.height / height) * (enlarged.value ? 1.35 : 1.06)
  const frameWidth = width * scale
  const frameHeight = height * scale
  context.clearRect(0, 0, canvas.width, canvas.height)
  context.drawImage(frames[pose], (canvas.width - frameWidth) / 2, (canvas.height - frameHeight) / 2, frameWidth, frameHeight)
}

function tick(time: number) {
  if (lastTime) phase += Math.min((time - lastTime) / 1000, .05)
  lastTime = time
  draw()
  frameId = requestAnimationFrame(tick)
}

function updateMotion() {
  cancelAnimationFrame(frameId)
  lastTime = 0
  reduced.value = preference.matches
  draw(true)
  if (!paused.value && !reduced.value && inView && !document.hidden) frameId = requestAnimationFrame(tick)
}

function toggleMotion() {
  paused.value = !paused.value
  updateMotion()
}

function toggleZoom() {
  enlarged.value = !enlarged.value
  draw(true)
}

onMounted(() => {
  const canvas = surface.value
  if (!canvas) return
  context = canvas.getContext('2d')
  preference = window.matchMedia('(prefers-reduced-motion: reduce)')
  preference.addEventListener('change', updateMotion)
  document.addEventListener('visibilitychange', updateMotion)
  buildFrames()
  observer = new ResizeObserver(() => {
    const dpr = Math.min(window.devicePixelRatio || 1, 2)
    canvas.width = Math.round(canvas.clientWidth * dpr)
    canvas.height = Math.round(canvas.clientHeight * dpr)
    draw(true)
  })
  observer.observe(canvas)
  intersection = new IntersectionObserver(([entry]) => {
    inView = entry.isIntersecting
    updateMotion()
  })
  intersection.observe(canvas)
  updateMotion()
})

onBeforeUnmount(() => {
  cancelAnimationFrame(frameId)
  observer?.disconnect()
  intersection?.disconnect()
  preference?.removeEventListener('change', updateMotion)
  document.removeEventListener('visibilitychange', updateMotion)
  frames.length = 0
})
</script>

<template>
  <section class="butterfly-field" aria-label="ASCII 蝴蝶">
    <canvas ref="surface" aria-hidden="true" />
    <div class="art-controls">
      <button type="button" :aria-pressed="enlarged" @click="toggleZoom">{{ enlarged ? '缩小' : '放大' }}</button>
      <button v-if="!reduced" type="button" :aria-pressed="paused" @click="toggleMotion">
        {{ paused ? '播放' : '暂停' }}
      </button>
    </div>
    <div class="art-brand">
      <span class="art-mark" aria-hidden="true">✦</span>
      <div><strong>XiaoZhaiOS</strong><span>个人工作空间</span></div>
    </div>
  </section>
</template>

<style scoped>
.butterfly-field {
  position: relative;
  display: grid;
  align-content: end;
  isolation: isolate;
  min-height: 400px;
  overflow: hidden;
  padding: 23px;
  border: 1px solid #b7ccff4d;
  border-radius: 23px;
  color: #edf4ff;
  background: radial-gradient(ellipse at 56% 43%, #344c7966, transparent 72%), #0c162b;
  box-shadow: inset 0 1px 1px #dce7ff33, 0 12px 26px #0c132c54;
}

canvas {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  z-index: -1;
}

.art-controls {
  position: absolute;
  top: 15px;
  right: 15px;
  display: flex;
  gap: 6px;
}

.art-controls button {
  padding: 5px 10px;
  color: #dceaff;
  background: #182943e8;
  border: 1px solid #c2d5ff4d;
  border-radius: 100px;
  cursor: pointer;
}

.art-brand { display: flex; align-items: center; gap: 10px; pointer-events: none; }
.art-brand strong { display: block; font-size: 19px; letter-spacing: -.025em; }
.art-brand div > span { display: block; color: #b2c0de; font-size: 12px; }
.art-mark {
  display: grid;
  width: 38px;
  height: 38px;
  place-items: center;
  border: 1px solid #d2e1ff65;
  border-radius: 12px;
  background: linear-gradient(145deg, #b5ceff60, #638bc830);
  box-shadow: inset 0 1px #fff6;
  font-size: 21px;
}
</style>
