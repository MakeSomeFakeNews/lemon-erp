<template>
  <div class="drawing" ref="container">
    <div class="tools">
      <a-button size="small" @click="fit">适合窗口</a-button>
      <a-button size="small" @click="magnify(1.5)">放大</a-button>
      <a-button size="small" @click="magnify(1 / 1.5)">缩小</a-button>
      <a-button size="small" :type="markers ? 'primary' : 'default'" @click="markers = !markers">拆料标记</a-button>
      <a-button v-if="!readonly" size="small" :type="select ? 'primary' : 'default'" @click="select = !select"
        >框选</a-button
      >
      <a-button v-if="!readonly" size="small" @click="emit('region', null)">整张布局</a-button>
      <span>{{ select ? '拖动选择标注锚点' : '滚轮缩放 · 拖动平移 · 双击放大局部' }}</span>
      <a-button size="small" class="expand" @click="fullscreen">{{ expanded ? '退出全屏' : '全屏看图' }}</a-button>
    </div>
    <canvas
      @dblclick="detail"
      ref="el"
      @pointerdown="down"
      @pointermove="move"
      @pointerup="up"
      @pointercancel="drag = null"
      @wheel.prevent="zoom"
    />
  </div>
</template>
<script setup>
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { prepare } from './scene'
const container = ref(),
  expanded = ref(false),
  markers = ref(false)
const props = defineProps({
  model: Object,
  layout: Object,
  region: Array,
  readonly: Boolean,
  highlight: String,
  linked: String,
})
const emit = defineEmits(['region'])
const el = ref(),
  select = ref(false)
let render,
  pending,
  width = 1,
  height = 1,
  dpr = 1
function refresh() {
  if (!pending)
    pending = requestAnimationFrame(() => {
      pending = null
      paint()
    })
}
function rebuild() {
  render = props.layout.scene ? prepare(props.layout, props.model, refresh) : null
  markers.value = !render
  fit()
}
function fullscreen() {
  if (document.fullscreenElement) document.exitFullscreen()
  else container.value.requestFullscreen()
}
function onFull() {
  expanded.value = document.fullscreenElement === container.value
}
let baseScale = 1,
  scale = 1,
  ox = 0,
  oy = 0,
  drag = null,
  observer
const X = (x) => x * scale + ox,
  Y = (y) => oy - y * scale
const point = (e) => [(e.offsetX - ox) / scale, (oy - e.offsetY) / scale]
function fit() {
  const c = el.value
  if (!c) return
  width = c.clientWidth
  height = c.clientHeight
  dpr = Math.min(3, Math.max(1, window.devicePixelRatio || 1))
  c.width = Math.round(width * dpr)
  c.height = Math.round(height * dpr)
  let left = Infinity,
    right = -Infinity,
    bottom = Infinity,
    top = -Infinity
  function include(x, y) {
    if (!Number.isFinite(x) || !Number.isFinite(y)) return
    left = Math.min(left, x)
    right = Math.max(right, x)
    bottom = Math.min(bottom, y)
    top = Math.max(top, y)
  }
  for (const [x, y, u, v] of props.layout.lines) {
    include(x, y)
    include(u, v)
  }
  for (const [x, y] of props.layout.labels) include(x, y)
  for (const [, x, y, a, b, c, d] of props.layout.scene?.arcs || []) {
    const w = Math.hypot(a, c),
      h = Math.hypot(b, d)
    include(x - w, y - h)
    include(x + w, y + h)
  }
  for (const t of props.layout.scene?.texts || []) include(t.x, t.y)
  for (const [, ...xy] of props.layout.scene?.solids || [])
    for (let i = 0; i < xy.length; i += 2) include(xy[i], xy[i + 1])
  for (const v of props.layout.scene?.views || []) {
    include(v.x - v.w / 2, v.y - v.h / 2)
    include(v.x + v.w / 2, v.y + v.h / 2)
  }
  for (const r of props.layout.scene?.images || [])
    for (let k = 0; k < 6; k += 2) include(r.corners[k], r.corners[k + 1])
  if (!Number.isFinite(left)) include(0, 0)
  scale = 0.94 * Math.min(width / (right - left || 1), height / (top - bottom || 1))
  baseScale = scale
  ox = width / 2 - ((right + left) * scale) / 2
  oy = height / 2 + ((bottom + top) * scale) / 2
  paint()
}
function paint(box = props.region) {
  const c = el.value
  if (!c) return
  const ctx = c.getContext('2d')
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  ctx.clearRect(0, 0, width, height)
  if (render) render(ctx, scale, ox, oy, width, height)
  else {
    ctx.strokeStyle = '#7393af'
    ctx.beginPath()
    for (const [x, y, u, v] of props.layout.lines) {
      if (
        Math.max(X(x), X(u)) < 0 ||
        Math.min(X(x), X(u)) > width ||
        Math.max(Y(y), Y(v)) < 0 ||
        Math.min(Y(y), Y(v)) > height
      )
        continue
      ctx.moveTo(X(x), Y(y))
      ctx.lineTo(X(u), Y(v))
    }
    ctx.stroke()
  }
  ctx.fillStyle = '#dae8ef'
  ctx.font = '11px sans-serif'
  // 全图突出用料编号，放大后按文字包围框避让相邻标注。
  const occupied = new Set()
  function label(x, y, text) {
    if (x < 0 || x > width || y < 10 || y > height) return
    const cells = []
    const end = Math.floor((x + Math.min(180, ctx.measureText(text).width)) / 12)
    for (let i = Math.floor(x / 12); i <= end; i++) {
      for (let j = Math.floor((y - 11) / 12); j <= Math.floor(y / 12); j++) {
        const key = i + ':' + j
        if (occupied.has(key)) return
        cells.push(key)
      }
    }
    cells.forEach((k) => occupied.add(k))
    ctx.fillText(text, x, y, 180)
  }
  if (props.highlight && props.linked) {
    const a = props.layout.rows.find((r) => r.id === props.highlight)
    const b = props.layout.rows.find((r) => r.id === props.linked)
    if (a && b) {
      ctx.save()
      ctx.strokeStyle = '#42f5da'
      ctx.lineWidth = 2
      ctx.setLineDash([5, 4])
      ctx.beginPath()
      ctx.moveTo(X(a.x), Y(a.y))
      ctx.lineTo(X(b.x), Y(b.y))
      ctx.stroke()
      ctx.restore()
    }
  }
  props.layout.rows.forEach(({ x, y, id, name }, i) => {
    const selected = props.highlight === id
    if (!markers.value && !selected && props.linked !== id) return
    ctx.fillStyle = selected ? '#ff806a' : '#ffcb58'
    ctx.beginPath()
    ctx.arc(X(x), Y(y), selected ? 7 : 4, 0, 2 * Math.PI)
    ctx.fill()
    label(X(x) + 7, Y(y) + 3, '#' + (i + 1) + ' ' + (name || ''))
  })
  if (!render && (scale >= baseScale * 1.8 || props.layout.rows.length === 0)) {
    ctx.fillStyle = '#dae8ef'
    for (const [x, y, text] of props.layout.labels) label(X(x), Y(y), text)
  }
  if (box) {
    const [x, y, u, v] = box
    const rect = [X(x), Y(y), X(u) - X(x), Y(v) - Y(y)]
    ctx.strokeStyle = '#5af9db'
    ctx.fillStyle = '#5af9db24'
    ctx.fillRect(...rect)
    ctx.strokeRect(...rect)
  }
}
function locate(row) {
  markers.value = true
  scale = baseScale * 5
  ox = width / 2 - row.x * scale
  oy = height / 2 + row.y * scale
  paint()
}
defineExpose({ locate })
function down(e) {
  el.value.setPointerCapture(e.pointerId)
  drag = { start: point(e), x: e.offsetX, y: e.offsetY, ox, oy }
}
function region(e) {
  const [x, y] = drag.start,
    [u, v] = point(e)
  return [Math.min(x, u), Math.min(y, v), Math.max(x, u), Math.max(y, v)]
}
function move(e) {
  if (!drag) return
  if (select.value) return paint(region(e))
  ox = drag.ox + e.offsetX - drag.x
  oy = drag.oy + e.offsetY - drag.y
  refresh()
}
function up(e) {
  if (!drag) return
  if (select.value && Math.abs(e.offsetX - drag.x) > 4 && Math.abs(e.offsetY - drag.y) > 4) emit('region', region(e))
  drag = null
  select.value = false
  paint()
}
function magnify(factor) {
  zoom({ offsetX: width / 2, offsetY: height / 2 }, factor)
}
function detail(e) {
  const [x, y] = point(e)
  const views = (props.layout.scene?.views || []).filter(
    (v) => Math.abs(x - v.x) <= v.w / 2 && Math.abs(y - v.y) <= v.h / 2,
  )
  const v = views.sort((a, b) => a.w * a.h - b.w * b.h)[0]
  if (!v) return zoom(e, 2)
  scale = 0.94 * Math.min(width / v.w, height / v.h)
  ox = width / 2 - v.x * scale
  oy = height / 2 + v.y * scale
  refresh()
}
function zoom(e, factor) {
  const [x, y] = point(e)
  scale = Math.min(1e5, Math.max(1e-9, scale * (factor || (e.deltaY > 0 ? 0.8 : 1.25))))
  ox = e.offsetX - x * scale
  oy = e.offsetY + y * scale
  refresh()
}
watch(() => [props.layout, props.model], rebuild)
watch(
  () => [props.region, props.highlight, props.linked, markers.value],
  () => paint(),
)
onMounted(() => {
  document.addEventListener('fullscreenchange', onFull)
  observer = new ResizeObserver(fit)
  observer.observe(el.value)
  rebuild()
})
onUnmounted(() => {
  observer?.disconnect()
  cancelAnimationFrame(pending)
  document.removeEventListener('fullscreenchange', onFull)
})
</script>
<style scoped>
.drawing {
  background: #111b26;
  border-radius: 8px;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}
canvas {
  width: 100%;
  height: clamp(300px, 40vh, 640px);
  display: block;
  touch-action: none;
  cursor: grab;
}
canvas:active {
  cursor: grabbing;
}
.drawing:fullscreen canvas {
  flex: 1;
  min-height: 0;
}
.tools {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #c5d4e1;
  background: #203043;
  padding: 8px 12px;
  font-size: 12px;
  flex-wrap: wrap;
}
.tools .expand {
  margin-left: auto;
}
</style>
