<script setup lang="ts">
import { requestGlassConfirmation } from '@/components/xiaozhai-ui/glassConfirmation'
import LoadingRows from '@/components/xiaozhai-ui/LoadingRows.vue'
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import { onMounted, reactive, ref } from 'vue'
import { http } from '@/api/http'
import type { ProviderConfigView, ProviderProbeResult } from '@/api/types'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import StatusPill from '@/components/biz/StatusPill.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import '@/components/biz/biz.css'

const feedback = useFeedback()

const providers = ref<ProviderConfigView[]>([])
const loading = ref(false)
const creating = ref(false)
const probeBusyId = ref('')
const deletingId = ref('')
const savingEdit = ref(false)
const editingId = ref('')
const probes = ref<Record<string, ProviderProbeResult>>({})

const form = reactive({
  name: '',
  baseUrl: '',
  apiKey: '',
  defaultModel: '',
  isMock: false
})

const editForm = reactive({
  name: '',
  baseUrl: '',
  defaultModel: '',
  apiKey: '',
  enabled: true
})

async function loadProviders() {
  loading.value = true
  try {
    const result = await http.get<{ items: ProviderConfigView[] }>('/api/v1/providers')
    providers.value = result.items ?? []
  } catch (err) {
    feedback.push('error', `加载供应商失败：${describeError(err)}`)
  } finally {
    loading.value = false
  }
}

async function createProvider() {
  if (!form.name.trim() || !form.defaultModel.trim()) {
    feedback.push('info', '名称与默认模型为必填')
    return
  }
  if (!form.isMock && !form.baseUrl.trim()) {
    feedback.push('info', '真实供应商必须填写 Base URL（Mock 可留空）')
    return
  }
  creating.value = true
  try {
    const created = await http.post<ProviderConfigView>('/api/v1/providers', {
      name: form.name.trim(),
      // Mock 供应商允许不填 Base URL，后端会固定为 mock://deterministic
      baseUrl: form.isMock && !form.baseUrl.trim() ? 'mock://deterministic' : form.baseUrl.trim(),
      apiKey: form.apiKey,
      defaultModel: form.defaultModel.trim(),
      isMock: form.isMock
    })
    providers.value = [created, ...providers.value]
    form.name = ''
    form.baseUrl = ''
    form.apiKey = ''
    form.defaultModel = ''
    form.isMock = false
    feedback.push('ok', '供应商已保存（密钥只回显掩码）')
  } catch (err) {
    feedback.push('error', `保存供应商失败：${describeError(err)}`)
  } finally {
    creating.value = false
  }
}

function startEdit(provider: ProviderConfigView) {
  editingId.value = provider.providerId
  editForm.name = provider.name
  editForm.baseUrl = provider.baseUrl
  editForm.defaultModel = provider.defaultModel
  editForm.apiKey = ''
  editForm.enabled = provider.status !== 'DISABLED'
}

function cancelEdit() {
  editingId.value = ''
}

async function saveEdit(provider: ProviderConfigView) {
  savingEdit.value = true
  try {
    const payload: Record<string, unknown> = {
      name: editForm.name.trim(),
      baseUrl: editForm.baseUrl.trim(),
      defaultModel: editForm.defaultModel.trim(),
      enabled: editForm.enabled
    }
    // 未重填密钥则保留旧密钥（OpenAPI：apiKey writeOnly + minLength 1）
    if (editForm.apiKey.trim()) {
      payload.apiKey = editForm.apiKey.trim()
    }
    const updated = await http.patch<ProviderConfigView>(
      `/api/v1/providers/${encodeURIComponent(provider.providerId)}`,
      payload
    )
    const index = providers.value.findIndex((item) => item.providerId === provider.providerId)
    if (index >= 0) {
      providers.value[index] = updated
    }
    editingId.value = ''
    feedback.push('ok', '供应商配置已更新')
  } catch (err) {
    feedback.push('error', `更新供应商失败：${describeError(err)}`)
  } finally {
    savingEdit.value = false
  }
}

async function probeProvider(provider: ProviderConfigView) {
  probeBusyId.value = provider.providerId
  try {
    const result = await http.post<ProviderProbeResult>(
      `/api/v1/providers/${encodeURIComponent(provider.providerId)}/probe`
    )
    probes.value = { ...probes.value, [provider.providerId]: result }
    feedback.push('ok', `探测完成：${result.status}（${result.latencyMs}ms）`)
    await loadProviders()
  } catch (err) {
    feedback.push('error', `探测失败：${describeError(err)}`)
  } finally {
    probeBusyId.value = ''
  }
}

async function deleteProvider(provider: ProviderConfigView) {
  if (deletingId.value) return
  if (!await requestGlassConfirmation('停用并删除供应商', `确认停用并删除供应商「${provider.name}」？历史调用快照会保留。`, '删除')) return
  deletingId.value = provider.providerId
  try {
    await http.delete<void>(`/api/v1/providers/${encodeURIComponent(provider.providerId)}`)
    providers.value = providers.value.filter((item) => item.providerId !== provider.providerId)
    feedback.push('ok', '供应商已停用，凭据已撤销')
  } catch (err) {
    feedback.push('error', `删除供应商失败：${describeError(err)}`)
  } finally {
    deletingId.value = ''
  }
}

onMounted(loadProviders)
</script>

<template>
  <div class="xz-page">
    <PageHeader title="模型供应商" description="管理 AI 模型的连接和配置。">
      <GlassRefresh type="button" class="xz-btn" :busy="loading" @click="loadProviders">
        {{ loading ? '刷新中…' : '刷新' }}
      </GlassRefresh>
    </PageHeader>

    <div class="xz-ui-desk xz-ui-desk--setup">
      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>新增供应商</span>
          <small>Base URL 会经过 SSRF 出站校验；Mock 供应商可不填密钥</small>
        </div>
        <div class="provider-form">
          <label class="xz-label">
            <span>名称</span>
            <input v-model="form.name" class="xz-input" type="text" placeholder="如 Local Mock" />
          </label>
          <label class="xz-label">
            <span>Base URL</span>
            <input
              v-model="form.baseUrl"
              class="xz-input"
              type="url"
              :placeholder="form.isMock ? 'Mock 可留空（自动 mock://deterministic）' : 'https://api.openai.com/v1'"
            />
          </label>
          <label class="xz-label">
            <span>API Key</span>
            <input v-model="form.apiKey" class="xz-input" type="password" placeholder="sk-..." autocomplete="off" />
          </label>
          <label class="xz-label">
            <span>默认模型</span>
            <input v-model="form.defaultModel" class="xz-input" type="text" placeholder="gpt-4o-mini" />
          </label>
          <div class="form-submit">
            <label class="xz-check">
              <input v-model="form.isMock" type="checkbox" />
              Mock 供应商
            </label>
            <GlassButton type="button" class="xz-btn primary" :disabled="creating" @click="createProvider">
              {{ creating ? '保存中…' : '保存供应商' }}
            </GlassButton>
          </div>
        </div>
      </GlassPanel>

      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>供应商列表</span>
          <small>{{ providers.length }} 项</small>
        </div>

        <LoadingRows v-if="loading && providers.length === 0" label="正在加载模型供应商" />
        <div v-else-if="providers.length === 0" class="xz-empty">暂无供应商配置</div>

        <div v-else class="provider-list">
          <article v-for="provider in providers" :key="provider.providerId" class="provider-card">
            <template v-if="editingId === provider.providerId">
              <div class="provider-edit">
                <label class="xz-label">
                  <span>名称</span>
                  <input v-model="editForm.name" class="xz-input" type="text" />
                </label>
                <label class="xz-label">
                  <span>Base URL</span>
                  <input v-model="editForm.baseUrl" class="xz-input" type="text" />
                </label>
                <label class="xz-label">
                  <span>默认模型</span>
                  <input v-model="editForm.defaultModel" class="xz-input" type="text" />
                </label>
                <label class="xz-label">
                  <span>新密钥（留空保留）</span>
                  <input v-model="editForm.apiKey" class="xz-input" type="password" autocomplete="off" />
                </label>
              </div>
              <div class="xz-row provider-edit-actions">
                <label class="xz-check">
                  <input v-model="editForm.enabled" type="checkbox" />
                  启用
                </label>
                <GlassButton
                  type="button"
                  class="xz-btn primary small"
                  :disabled="savingEdit"
                  @click="saveEdit(provider)"
                >
                  保存
                </GlassButton>
                <GlassButton type="button" class="xz-btn small" @click="cancelEdit">取消</GlassButton>
              </div>
            </template>

            <template v-else>
              <div class="provider-head">
                <div class="provider-name">
                  {{ provider.name }}
                  <span v-if="provider.isMock" class="xz-pill warn">Mock</span>
                  <StatusPill :status="provider.status" />
                </div>
                <div class="xz-row">
                  <GlassButton
                    type="button"
                    class="xz-btn small"
                    :disabled="probeBusyId === provider.providerId"
                    @click="probeProvider(provider)"
                  >
                    {{ probeBusyId === provider.providerId ? '探测中…' : '连通性探测' }}
                  </GlassButton>
                  <GlassButton type="button" class="xz-btn small" @click="startEdit(provider)">编辑</GlassButton>
                  <GlassButton
                    type="button"
                    class="xz-btn small danger"
                    :disabled="deletingId === provider.providerId"
                    @click="deleteProvider(provider)"
                  >
                    删除
                  </GlassButton>
                </div>
              </div>

              <div class="provider-meta">
                <span class="xz-mono">{{ provider.providerId }}</span>
                <span class="xz-mono">baseUrl: {{ provider.baseUrl }}</span>
                <span class="xz-mono">key: {{ provider.maskedKey || '（mock 无密钥）' }}</span>
                <span class="xz-mono">model: {{ provider.defaultModel }}</span>
              </div>

              <div v-if="probes[provider.providerId]" class="probe-result">
                <span class="probe-label">最近探测</span>
                <StatusPill :status="probes[provider.providerId].status" />
                <span class="xz-mono">{{ probes[provider.providerId].latencyMs }}ms</span>
                <span class="probe-cap">
                  streaming: {{ probes[provider.providerId].capabilities?.streaming ?? 'UNKNOWN' }}
                </span>
                <span class="probe-cap">
                  tools: {{ probes[provider.providerId].capabilities?.tools ?? 'UNKNOWN' }}
                </span>
                <span class="probe-cap">
                  vision: {{ probes[provider.providerId].capabilities?.vision ?? 'UNKNOWN' }}
                </span>
              </div>
            </template>
          </article>
        </div>
      </GlassPanel>
    </div>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.provider-form {
  display: grid;
  grid-template-columns: 160px minmax(0, 1.4fr) 180px 150px auto;
  gap: 10px;
  align-items: end;
}

.form-submit {
  display: flex;
  flex-direction: column;
  gap: 8px;
  align-items: flex-start;
}

@media (max-width: 1200px) {
  .provider-form {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.provider-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.provider-card {
  border: 1px solid #b1c5f03b;
  border-radius: 9px;
  padding: 12px;
  background: #23324c;
}

.provider-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.provider-name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: #f0f3ff;
}

.provider-meta {
  margin-top: 8px;
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 11px;
  color: #b8c5e3;
}

.probe-result {
  margin-top: 8px;
  padding: 7px 10px;
  border-radius: 6px;
  background: #192943;
  border: 1px solid #b1c5f03b;
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 11px;
  color: #cad5ee;
}

.probe-label {
  font-weight: 600;
  color: #f0f3ff;
}

.probe-cap {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}

.provider-edit {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

.provider-edit-actions {
  margin-top: 10px;
}

@media (max-width: 1000px) {
  .provider-edit {
    grid-template-columns: 1fr;
  }
}
</style>
