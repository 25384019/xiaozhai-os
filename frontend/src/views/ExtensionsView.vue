<script setup lang="ts">
import GlassAccordion from '@/components/xiaozhai-ui/GlassAccordion.vue'
import GlassSwitch from '@/components/xiaozhai-ui/GlassSwitch.vue'
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import { computed, onMounted, ref } from 'vue'
import { http } from '@/api/http'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import StatusPill from '@/components/biz/StatusPill.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import '@/components/biz/biz.css'

interface ExtensionTool {
  toolKey: string
  toolVersion: string
  enabled: boolean
  riskLevel?: string
  ownerAppKey?: string
  idempotentMode?: string
  version?: number
  inputSchema?: Record<string, unknown>
  outputSchema?: Record<string, unknown>
}

const feedback = useFeedback()

const tools = ref<ExtensionTool[]>([])
const loading = ref(false)
const busyKey = ref('')
const keyword = ref('')

const filteredTools = computed(() => {
  const query = keyword.value.trim().toLowerCase()
  if (!query) return tools.value
  return tools.value.filter(
    (tool) =>
      tool.toolKey.toLowerCase().includes(query) ||
      (tool.ownerAppKey ?? '').toLowerCase().includes(query) ||
      (tool.riskLevel ?? '').toLowerCase().includes(query)
  )
})

const enabledCount = computed(() => tools.value.filter((tool) => tool.enabled).length)

async function loadTools() {
  loading.value = true
  try {
    const page = await http.get<{ items: ExtensionTool[] }>('/api/v1/extensions/tools?limit=100')
    tools.value = page.items ?? []
  } catch (err) {
    feedback.push('error', `加载工具目录失败：${describeError(err)}`)
  } finally {
    loading.value = false
  }
}

async function toggleTool(tool: ExtensionTool) {
  busyKey.value = tool.toolKey
  const nextEnabled = !tool.enabled
  try {
    const updated = await http.patch<ExtensionTool>(
      `/api/v1/extensions/tools/${encodeURIComponent(tool.toolKey)}`,
      { toolVersion: tool.toolVersion, enabled: nextEnabled }
    )
    const index = tools.value.findIndex((item) => item.toolKey === tool.toolKey)
    if (index >= 0) {
      tools.value[index] = { ...tools.value[index], ...updated }
    }
    feedback.push('ok', `${tool.toolKey} 已${nextEnabled ? '启用' : '停用'}`)
  } catch (err) {
    feedback.push('error', `切换工具状态失败：${describeError(err)}`)
  } finally {
    busyKey.value = ''
  }
}

function schemaText(schema?: Record<string, unknown>): string {
  if (!schema) return '（未提供）'
  try {
    return JSON.stringify(schema, null, 2)
  } catch {
    return String(schema)
  }
}

onMounted(loadTools)
</script>

<template>
  <div class="xz-page">
    <PageHeader title="工具目录" description="查看助手可以使用的工具。">
      <div class="xz-row">
        <span class="xz-pill info">已启用 {{ enabledCount }} / {{ tools.length }}</span>
        <input v-model="keyword" class="xz-input search-input" type="text" placeholder="按 toolKey / 风险 / 归属过滤" />
        <GlassRefresh type="button" class="xz-btn" :busy="loading" @click="loadTools">
          {{ loading ? '刷新中…' : '刷新' }}
        </GlassRefresh>
      </div>
    </PageHeader>

    <GlassPanel class="xz-panel">
      <div class="xz-panel-title">
        <span>工具目录</span>
        <small>只读全局 ext_tool_definition，仅写本人 ext_tool_user_state</small>
      </div>

      <div v-if="filteredTools.length === 0" class="xz-empty">
        {{ loading ? '加载中…' : '暂无工具定义' }}
      </div>

      <table v-else class="xz-table">
        <thead>
          <tr>
            <th>工具</th>
            <th>版本</th>
            <th>归属应用</th>
            <th>风险等级</th>
            <th>幂等模式</th>
            <th>状态</th>
            <th>开关</th>
            <th>Schema</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="tool in filteredTools" :key="tool.toolKey">
            <td class="xz-mono">{{ tool.toolKey }}</td>
            <td>{{ tool.toolVersion }}</td>
            <td>{{ tool.ownerAppKey || '-' }}</td>
            <td><StatusPill :status="tool.riskLevel || 'UNKNOWN'" /></td>
            <td class="xz-mono">{{ tool.idempotentMode || '-' }}</td>
            <td>
              <span class="xz-pill" :class="tool.enabled ? 'ok' : 'muted'">
                {{ tool.enabled ? 'ENABLED' : 'DISABLED' }}
              </span>
            </td>
            <td>
              <GlassSwitch :checked="tool.enabled" :label="'启用 ' + tool.toolKey"
                :disabled="busyKey === tool.toolKey" @toggle="toggleTool(tool)" />
            </td>
            <td>
              <GlassAccordion class="schema-details" label="查看结构">
                <div class="schema-block">
                  <div class="schema-label">inputSchema</div>
                  <pre>{{ schemaText(tool.inputSchema) }}</pre>
                  <div class="schema-label">outputSchema</div>
                  <pre>{{ schemaText(tool.outputSchema) }}</pre>
                </div>
              </GlassAccordion>
            </td>
          </tr>
        </tbody>
      </table>
    </GlassPanel>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.search-input {
  width: 240px;
  padding: 5px 9px;
  font-size: 12px;
}

.schema-details summary {
  font-size: 11px;
  color: #c3b8ff;
  cursor: pointer;
}

.schema-block {
  position: relative;
  z-index: 5;
  margin-top: 6px;
  width: 360px;
  background: #0f172a;
  border-radius: 7px;
  padding: 8px 10px;
}

.schema-label {
  font-size: 10px;
  color: #93c5fd;
  margin: 4px 0 2px;
}

.schema-block pre {
  margin: 0;
  color: #e2e8f0;
  font-size: 10px;
  line-height: 1.55;
  max-height: 180px;
  overflow: auto;
}
</style>
