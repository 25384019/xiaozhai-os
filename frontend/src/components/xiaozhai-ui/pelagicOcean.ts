// Rendering port of XiaoZhai UI/components/ascii-jellyfish-prompt.html.
// The original bell, arms and tentacles form a luminance mask sampled into an ASCII atlas.
const cell = 5
const poseWidth = 250
const poseHeight = 375
const poseCount = 32
const chars = ' .,:;+=*#%@'
const colors = ['#263c62', '#365583', '#4a77a0', '#6b98c2', '#8eb7db', '#b5d2ef', '#e0eeff']
const fullTurn = Math.PI * 2

type OceanPointer = { x: number; y: number }

function random(seed: number) {
  const value = Math.sin(seed * 127.1 + 311.7) * 43758.5453
  return value - Math.floor(value)
}

function surface(width: number, height: number) {
  const element = document.createElement('canvas')
  element.width = width
  element.height = height
  return element
}

function drawBell(context: CanvasRenderingContext2D, phase: number, radiusX: number, radiusY: number) {
  const x = 125
  const y = 103
  context.beginPath()
  context.moveTo(x - radiusX, y)
  context.bezierCurveTo(x - radiusX * .95, y - radiusY * 1.33, x + radiusX * .95, y - radiusY * 1.33, x + radiusX, y)
  for (let index = 16; index >= 0; index--) {
    const fraction = index / 16
    context.lineTo(x - radiusX + fraction * radiusX * 2,
      y + Math.sin(fraction * Math.PI) * 12 + Math.sin(fraction * Math.PI * 12 + phase) * 2.2)
  }
  context.closePath()

  const glow = context.createRadialGradient(x - 19, y - radiusY * .55, 2, x, y - 12, radiusX)
  glow.addColorStop(0, 'rgba(255,255,255,.78)')
  glow.addColorStop(.36, 'rgba(200,200,200,.48)')
  glow.addColorStop(.75, 'rgba(120,120,120,.17)')
  glow.addColorStop(1, 'rgba(200,200,200,.38)')
  context.fillStyle = glow
  context.fill()
  context.strokeStyle = 'rgba(230,230,230,.7)'
  context.lineWidth = 2
  context.stroke()

  context.save()
  context.clip()
  for (let channel = -8; channel <= 8; channel++) {
    const fraction = channel / 8
    context.beginPath()
    context.moveTo(x + fraction * 10, y - radiusY * .88)
    context.quadraticCurveTo(x + fraction * radiusX * .52, y - radiusY * .6, x + fraction * radiusX * .94, y + 8)
    context.strokeStyle = 'rgba(240,240,240,' + (.11 + .12 * (1 - Math.abs(fraction))) + ')'
    context.lineWidth = 1.3
    context.stroke()
  }
  context.restore()
  context.beginPath()
  context.ellipse(x, y + 4, radiusX * .98, 11, 0, 0, fullTurn)
  context.strokeStyle = 'rgba(255,255,255,.6)'
  context.lineWidth = 2
  context.stroke()
}

function drawTentacles(context: CanvasRenderingContext2D, phase: number, radiusX: number) {
  for (let arm = 0; arm < 7; arm++) {
    const length = 124 + random(arm + 17) * 80
    const base = 125 + (arm - 3) * 13
    for (const side of [-1, 1]) {
      context.beginPath()
      for (let index = 0; index <= 70; index++) {
        const t = index / 70
        const x = base + Math.sin(t * 7 + phase + arm * .76) * t * 13 +
          Math.sin(t * 22 - phase + arm) * 3.5 + side * (3.8 * (1 - t) + 1.2)
        const y = 111 + t * length
        if (index === 0) context.moveTo(x, y)
        else context.lineTo(x, y)
      }
      context.strokeStyle = 'rgba(210,210,210,' + (.2 + random(arm + 21) * .24) + ')'
      context.lineWidth = 1.8
      context.stroke()
    }
  }

  for (let strand = 0; strand < 22; strand++) {
    const bias = strand / 21 * 2 - 1
    const base = 125 + bias * radiusX * .94
    const length = 120 + random(strand + 70) * 142
    const sway = 13 + random(strand) * 17
    const fade = context.createLinearGradient(0, 103, 0, 103 + length)
    fade.addColorStop(0, 'rgba(255,255,255,.62)')
    fade.addColorStop(.5, 'rgba(205,205,205,.42)')
    fade.addColorStop(1, 'rgba(130,130,130,0)')
    context.beginPath()
    for (let index = 0; index <= 80; index++) {
      const t = index / 80
      const x = base + bias * t * 8 + Math.sin(t * 6.5 + phase + strand * .42) * t * sway +
        Math.sin(t * 16 - phase + strand) * t * 4
      const y = 110 + t * length
      if (index === 0) context.moveTo(x, y)
      else context.lineTo(x, y)
    }
    context.strokeStyle = fade
    context.lineWidth = 1.4 + random(strand + 11)
    context.stroke()
  }
}

let cachedPoses: HTMLCanvasElement[] | undefined

function getPoses() {
  if (cachedPoses) return cachedPoses
  const mask = surface(poseWidth, poseHeight)
  const brush = mask.getContext('2d', { willReadFrequently: true })
  const atlas = surface(chars.length * cell * 2, colors.length * cell * 2)
  const glyphs = atlas.getContext('2d')
  if (!brush || !glyphs) return []
  glyphs.scale(2, 2)
  glyphs.font = '7px monospace'
  glyphs.textAlign = 'center'
  glyphs.textBaseline = 'middle'
  colors.forEach((color, level) => {
    glyphs.fillStyle = color
    Array.from(chars).forEach((glyph, index) => {
      glyphs.fillText(glyph, index * cell + cell / 2, level * cell + cell / 2 + .3)
    })
  })

  cachedPoses = []
  for (let frame = 0; frame < poseCount; frame++) {
    const phase = frame / poseCount * fullTurn
    const pulse = Math.sin(phase)
    const radiusX = 92 + pulse * 8
    brush.clearRect(0, 0, poseWidth, poseHeight)
    brush.save()
    brush.globalCompositeOperation = 'lighter'
    drawBell(brush, phase, radiusX, 60 - pulse * 8)
    drawTentacles(brush, phase, radiusX)
    brush.restore()

    const pixels = brush.getImageData(0, 0, poseWidth, poseHeight).data
    const frameCanvas = surface(poseWidth * 2, poseHeight * 2)
    const output = frameCanvas.getContext('2d')
    if (!output) continue
    output.scale(2, 2)
    for (let y = 0; y < poseHeight; y += cell) {
      for (let x = 0; x < poseWidth; x += cell) {
        let total = 0
        let peak = 0
        for (let row = 0; row < cell; row++) {
          for (let col = 0; col < cell; col++) {
            const pixel = ((y + row) * poseWidth + x + col) * 4
            const light = pixels[pixel] * pixels[pixel + 3] / 255
            total += light
            peak = Math.max(peak, light)
          }
        }
        const brightness = (total / 25 * .62 + peak * .38) / 255
        if (brightness < .075) continue
        const noise = random(x / cell * 71 + y / cell * 389 + Math.floor(frame / 2) * 137)
        const character = Math.max(1, Math.min(chars.length - 1, Math.floor(brightness ** .49 * 10 + (noise - .5) * 2.5)))
        const color = Math.max(0, Math.min(colors.length - 1, Math.floor(brightness * 8 + noise * .9)))
        output.drawImage(atlas, character * cell * 2, color * cell * 2, cell * 2, cell * 2, x, y, cell, cell)
      }
    }
    cachedPoses.push(frameCanvas)
  }
  return cachedPoses
}

export function createPelagicOcean(canvas: HTMLCanvasElement) {
  const context = canvas.getContext('2d', { alpha: false })
  if (!context) return
  const poses = getPoses()
  if (!poses.length) return

  const swarm = [
    { x: .11, y: .36, size: 1.34, phase: .1, speed: 12, opacity: .93, tilt: -.16 },
    { x: .82, y: .23, size: 1.12, phase: 1.4, speed: 9, opacity: .88, tilt: .13 },
    { x: .92, y: .79, size: .86, phase: 2.8, speed: 14, opacity: .69, tilt: .22 },
    { x: .24, y: .80, size: .78, phase: 3.6, speed: 10, opacity: .77, tilt: -.18 },
    { x: .42, y: .09, size: .57, phase: 4.2, speed: 7, opacity: .48, tilt: .07 },
    { x: .61, y: .97, size: 1.06, phase: 5.2, speed: 11, opacity: .55, tilt: .14 },
    { x: .03, y: .74, size: .46, phase: 2, speed: 8, opacity: .39, tilt: -.28 }
  ].map(item => ({ ...item, offsetX: 0, offsetY: 0 }))
  const particles = Array.from({ length: 90 }, (_, i) => [random(i + 500), random(i + 720), random(i + 950)])
  let width = 0
  let height = 0
  let ratio = 1
  let background: CanvasGradient | undefined

  function draw(time: number, dt: number, pointer: OceanPointer | null) {
    if (!context || !background || !width || !height) return
    context.setTransform(ratio, 0, 0, ratio, 0, 0)
    context.fillStyle = background
    context.fillRect(0, 0, width, height)
    context.font = '9px monospace'

    for (const [x, y, brightness] of particles) {
      context.fillStyle = 'rgba(145,178,225,' + (.04 + brightness * .15) + ')'
      const drift = time * (2 + brightness) % height
      context.fillText(brightness > .85 ? '+' : '.', x * width, (y * height - drift + height) % height)
    }

    const size = Math.max(.62, Math.min(1.25, width / 1150))
    const ease = 1 - Math.exp(-dt * 3.4)
    for (const item of swarm) {
      const scale = item.size * size
      const x = item.x * width + Math.sin(time * .26 + item.phase) * 22
      const track = height + poseHeight * scale
      const drift = time * item.speed % track
      const y = (item.y * height - drift + poseHeight * scale * .54 + track) % track - poseHeight * scale * .54
      const dx = pointer ? x - pointer.x : 0
      const dy = pointer ? y - pointer.y : 0
      const distance = Math.hypot(dx, dy)
      const force = pointer && distance < 180 ? (1 - distance / 180) * 65 / Math.max(distance, 1) : 0
      item.offsetX += (dx * force - item.offsetX) * ease
      item.offsetY += (dy * force - item.offsetY) * ease
      const pose = (time / 3.6 + item.phase) % 1 * poses.length
      const index = Math.floor(pose)
      const fraction = pose - index
      context.save()
      context.translate(x + item.offsetX, y + item.offsetY)
      context.rotate(item.tilt + Math.sin(time * .4 + item.phase) * .055)
      context.globalAlpha = item.opacity * (1 - fraction * .75)
      context.drawImage(poses[index], -poseWidth * scale / 2, -poseHeight * scale * .2, poseWidth * scale, poseHeight * scale)
      context.globalAlpha = item.opacity * fraction
      context.drawImage(poses[(index + 1) % poses.length], -poseWidth * scale / 2, -poseHeight * scale * .2, poseWidth * scale, poseHeight * scale)
      context.restore()
    }
  }

  function resize() {
    if (!context) return
    width = canvas.clientWidth
    height = canvas.clientHeight
    if (!width || !height) return
    ratio = Math.min(window.devicePixelRatio || 1, 2)
    canvas.width = Math.round(width * ratio)
    canvas.height = Math.round(height * ratio)
    context.setTransform(ratio, 0, 0, ratio, 0, 0)
    background = context.createRadialGradient(width * .5, height * .45, 0, width * .5, height * .45, Math.max(width, height) * .6)
    background.addColorStop(0, '#101927')
    background.addColorStop(1, '#060c16')
  }

  return { draw, resize }
}
