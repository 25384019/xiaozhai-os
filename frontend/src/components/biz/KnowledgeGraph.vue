<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Graph } from '@antv/g6'
import type { GraphData } from '@antv/g6'
import { ApiError, http } from '@/api/http'
import { describeError } from './useFeedback'

/**
 * 知识图谱视图（@antv/g6 5.x）。
 *
 * 数据来源：`GET /api/v1/kb/graph`（kb-upgrade 提供，基于真实
 * kb_doc_tag / kb_doc_link 关系，前端不做任何随机造点）。
 * 本组件只负责交互：缩放、拖拽、搜索、关联高亮、点击打开文档、按需加载。
 */
interface GraphNodeDto {
  id: string
  type: string
  label: string
  docId?: string | null
  weight?: number
}

interface GraphEdgeDto {
  id: string
  source: string
  target: string
  type: string
  weight?: number
}

interface GraphViewDto {
  nodes: GraphNodeDto[]
  edges: GraphEdgeDto[]
  documentCount?: number
  tagCount?: number
}

const props = defineProps<{ kbId?: string }>()
const emit = defineEmits<{ 'open-document': [docId: string] }>()

const container = ref<HTMLElement | null>(null)
const loading = ref(false)
const error = ref('')
const ready = ref(false)
const query = ref('')
const summary = ref({ documents: 0, tags: 0, edges: 0 })

let graph: Graph | null = null
let nodes: GraphNodeDto[] = []
let edges: GraphEdgeDto[] = []
let themeObserver: MutationObserver | null = null
let mounted = false

const empty = computed(() => ready.value && nodes.length === 0)

function readColors() {
  const style = getComputedStyle(document.documentElement)
  const read = (name: string, fallback: string) => style.getPropertyValue(name).trim() || fallback
  return {
    docFill: read('--accent', '#276f7b'),
    tagFill: read('--warn', '#8a5419'),
    nodeStroke: read('--border', 'rgba(62,91,105,0.35)'),
    label: read('--ink', '#17252d'),
    labelBg: read('--surface', 'rgba(255,255,255,0.78)'),
    edge: read('--border', 'rgba(62,91,105,0.35)'),
    accent: read('--accent-ink', '#215b67')
  }
}

function destroyGraph(): void {
  if (graph) {
    graph.destroy()
    graph = null
  }
}

async function renderGraph(): Promise<void> {
  destroyGraph()
  const host = container.value
  if (!host || nodes.length === 0) {
    ready.value = true
    return
  }
  const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches
  const colors = readColors()
  const data: GraphData = {
    nodes: nodes.map((node) => ({
      id: node.id,
      data: { label: node.label, kind: node.type, docId: node.docId ?? null }
    })),
    edges: edges.map((edge) => ({
      id: edge.id,
      source: edge.source,
      target: edge.target,
      data: { kind: edge.type }
    }))
  }

  const instance = new Graph({
    container: host,
    data,
    autoFit: 'view',
    layout: {
      type: 'd3-force',
      link: { distance: 110 },
      collide: { radius: 42 },
      animate: !reduced
    },
    node: {
      type: 'circle',
      style: {
        size: (datum) => (datum?.data?.kind === 'TAG' ? 18 : 26),
        fill: (datum) => (datum?.data?.kind === 'TAG' ? colors.tagFill : colors.docFill),
        stroke: colors.nodeStroke,
        lineWidth: 1.2,
        cursor: 'pointer',
        labelText: (datum) => String(datum?.data?.label ?? datum?.id ?? ''),
        labelFill: colors.label,
        labelFontSize: 11,
        labelPlacement: 'bottom',
        labelBackground: true,
        labelBackgroundFill: colors.labelBg,
        labelBackgroundRadius: 4
      },
      state: {
        highlight: {
          stroke: colors.accent,
          lineWidth: 2.5,
          halo: true,
          haloStroke: colors.accent,
          haloLineWidth: 8,
          labelFontWeight: 700
        },
        dim: {
          opacity: 0.16
        }
      }
    },
    edge: {
      type: 'line',
      style: {
        stroke: colors.edge,
        lineWidth: (datum) => (datum?.data?.kind === 'DOC_LINK' ? 1.6 : 0.9),
        opacity: 0.5
      }
    },
    behaviors: [
      'zoom-canvas',
      'drag-canvas',
      'drag-element',
      'click-select',
      { type: 'hover-activate', degree: 1 },
      'focus-element'
    ]
  })

  instance.on('node:click', (event: unknown) => {
    const target = (event as { target?: { id?: string } }).target
    const nodeId = target?.id
    if (!nodeId) return
    const node = nodes.find((item) => item.id === nodeId)
    if (node?.type === 'DOC' && node.docId) {
      emit('open-document', node.docId)
    }
  })

  await instance.render()
  graph = instance
  ready.value = true
  applySearch()
}

async function loadGraph(): Promise<void> {
  loading.value = true
  error.value = ''
  ready.value = false
  try {
    const params = new URLSearchParams({ limit: '300' })
    if (props.kbId) params.set('kbId', props.kbId)
    const result = await http.get<GraphViewDto>(`/api/v1/kb/graph?${params.toString()}`)
    nodes = result.nodes ?? []
    edges = result.edges ?? []
    summary.value = {
      documents: result.documentCount ?? nodes.filter((node) => node.type === 'DOC').length,
      tags: result.tagCount ?? nodes.filter((node) => node.type === 'TAG').length,
      edges: edges.length
    }
    // G6 measures its host at construction time; reveal the v-show container first.
    loading.value = false
    await nextTick()
    await renderGraph()
  } catch (err) {
    destroyGraph()
    if (err instanceof ApiError && err.status === 404) {
      error.value = '当前后端尚未提供图谱接口（GET /api/v1/kb/graph）。请等待知识库升级分支合入后刷新。'
    } else {
      error.value = `图谱加载失败：${describeError(err)}`
    }
  } finally {
    loading.value = false
  }
}

function applySearch(): void {
  if (!graph) return
  const term = query.value.trim().toLocaleLowerCase()
  if (!term) {
    const cleared: Record<string, string[]> = {}
    nodes.forEach((node) => {
      cleared[node.id] = []
    })
    void graph.setElementState(cleared)
    return
  }
  const matched = new Set<string>()
  nodes.forEach((node) => {
    if (node.label.toLocaleLowerCase().includes(term)) matched.add(node.id)
  })
  // 关联高亮：命中节点的直接邻居也保留高亮
  edges.forEach((edge) => {
    if (matched.has(edge.source)) matched.add(edge.target)
    if (matched.has(edge.target)) matched.add(edge.source)
  })
  const states: Record<string, string[]> = {}
  nodes.forEach((node) => {
    states[node.id] = matched.has(node.id) ? ['highlight'] : ['dim']
  })
  void graph.setElementState(states)
}

function zoomBy(ratio: number): void {
  void graph?.zoomBy(ratio)
}

function fitView(): void {
  void graph?.fitView()
}

watch(query, applySearch)
watch(
  () => props.kbId,
  () => {
    if (mounted) void loadGraph()
  }
)

onMounted(() => {
  mounted = true
  // 主题切换时重建图，确保节点/文字颜色跟随 Liquid Precision 双主题
  themeObserver = new MutationObserver(() => {
    if (nodes.length > 0) void renderGraph()
  })
  themeObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['data-xz-theme'] })
  void loadGraph()
})

onBeforeUnmount(() => {
  mounted = false
  themeObserver?.disconnect()
  themeObserver = null
  destroyGraph()
})
</script>

<template>
  <div class="kb-graph">
    <div class="graph-toolbar">
      <div class="graph-summary">
        <span class="xz-pill info">{{ summary.documents }} 文档</span>
        <span class="xz-pill warn">{{ summary.tags }} 标签</span>
        <span class="xz-pill muted">{{ summary.edges }} 关系</span>
      </div>
      <div class="graph-actions">
        <input
          v-model="query"
          class="xz-input graph-search"
          type="search"
          placeholder="搜索节点并高亮关联…"
          aria-label="搜索图谱节点"
        />
        <button type="button" class="xz-btn small" aria-label="放大" @click="zoomBy(1.2)">＋</button>
        <button type="button" class="xz-btn small" aria-label="缩小" @click="zoomBy(0.8)">－</button>
        <button type="button" class="xz-btn small" @click="fitView">适配</button>
      </div>
    </div>

    <div v-if="loading" class="graph-state" role="status">正在加载真实文档关系…</div>
    <div v-else-if="error" class="graph-state error" role="alert">{{ error }}</div>
    <div v-else-if="empty" class="graph-state" role="status">
      当前知识库还没有可展示的关系。给文档打标签或在正文里写 <code>[[另一篇文档标题]]</code> 后，这里会出现真实的节点与连线。
    </div>
    <div v-show="!loading && !error && !empty" ref="container" class="graph-canvas" />
  </div>
</template>

<style scoped>
.kb-graph {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.graph-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.graph-summary {
  display: inline-flex;
  gap: 6px;
  flex-wrap: wrap;
}

.graph-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.graph-search {
  width: 210px;
  min-height: 30px;
  padding: 4px 10px;
  font-size: 12px;
}

.graph-canvas {
  width: 100%;
  height: 460px;
  border: 1px solid var(--line, rgba(62, 91, 105, 0.16));
  border-radius: 12px;
  background:
    radial-gradient(ellipse at 20% 10%, var(--accent-soft, rgba(87, 165, 174, 0.13)), transparent 55%),
    var(--inset, rgba(232, 240, 243, 0.76));
  overflow: hidden;
}

.graph-state {
  min-height: 220px;
  display: grid;
  align-content: center;
  justify-items: center;
  gap: 8px;
  padding: 18px;
  text-align: center;
  border: 1px dashed var(--line, rgba(62, 91, 105, 0.2));
  border-radius: 12px;
  color: var(--muted);
  font-size: 13px;
  line-height: 1.7;
}

.graph-state.error {
  color: var(--danger, #a33142);
  border-color: var(--danger-line, rgba(232, 180, 190, 0.9));
}

.graph-state code {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  padding: 1px 5px;
  border-radius: 5px;
  background: var(--soft, rgba(255, 255, 255, 0.48));
}

@media (max-width: 767px) {
  .graph-canvas {
    height: 320px;
  }

  .graph-search {
    width: 100%;
  }
}
</style>
