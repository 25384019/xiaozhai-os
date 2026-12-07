<script setup lang="ts">
import { requestGlassConfirmation } from '@/components/xiaozhai-ui/glassConfirmation'
import LoadingRows from '@/components/xiaozhai-ui/LoadingRows.vue'
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassSelect from '@/components/xiaozhai-ui/GlassSelect.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import { computed, onMounted, reactive, ref } from 'vue'
import { http } from '@/api/http'
import type { ApprovalTicket, AuthGrant, CreateGrantRequest, CursorPage } from '@/api/types'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import StatusPill from '@/components/biz/StatusPill.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import { formatDateTime } from '@/components/biz/format'
import '@/components/biz/biz.css'

const feedback = useFeedback()

const approvals = ref<ApprovalTicket[]>([])
const approvalsLoading = ref(false)
const statusFilter = ref('PENDING')
const comments = ref<Record<string, string>>({})
const decidingId = ref('')

const grants = ref<AuthGrant[]>([])
const grantsLoading = ref(false)
const creatingGrant = ref(false)
const revokingId = ref('')

const grantForm = reactive<CreateGrantRequest>({
  granteeType: 'AGENT',
  resourceDomain: 'KB',
  resourceScopeRef: '',
  actionScope: 'READ',
  destination: '',
  expiresAt: null
})

const pendingCount = computed(
  () => approvals.value.filter((item) => item.status === 'PENDING').length
)

let approvalsRequest = 0

async function loadApprovals() {
  const request = ++approvalsRequest
  approvalsLoading.value = true
  try {
    const params = new URLSearchParams({ limit: '50' })
    if (statusFilter.value) {
      params.set('status', statusFilter.value)
    }
    const page = await http.get<CursorPage<ApprovalTicket>>(`/api/v1/auth/approvals?${params.toString()}`)
    if (request === approvalsRequest) approvals.value = page.items ?? []
  } catch (err) {
    if (request === approvalsRequest) feedback.push('error', `加载审批单失败：${describeError(err)}`)
  } finally {
    if (request === approvalsRequest) approvalsLoading.value = false
  }
}

async function decide(ticket: ApprovalTicket, decision: 'APPROVED' | 'REJECTED') {
  if (decidingId.value) return
  decidingId.value = ticket.approvalId
  try {
    const updated = await http.post<ApprovalTicket>(
      `/api/v1/auth/approvals/${encodeURIComponent(ticket.approvalId)}/decision`,
      { decision, comment: comments.value[ticket.approvalId]?.trim() || undefined }
    )
    const index = approvals.value.findIndex((item) => item.approvalId === ticket.approvalId)
    if (statusFilter.value === 'PENDING') {
      // PENDING 视图下裁决完成后立即移出列表
      approvals.value = approvals.value.filter((item) => item.approvalId !== ticket.approvalId)
    } else if (index >= 0) {
      approvals.value[index] = updated
    }
    feedback.push('ok', decision === 'APPROVED' ? '已同意该操作' : '已拒绝该操作')
  } catch (err) {
    feedback.push('error', `提交审批决定失败：${describeError(err)}`)
    await loadApprovals()
  } finally {
    decidingId.value = ''
  }
}

async function loadGrants() {
  grantsLoading.value = true
  try {
    const result = await http.get<{ items: AuthGrant[] }>('/api/v1/auth/grants')
    grants.value = result.items ?? []
  } catch (err) {
    feedback.push('error', `加载授权失败：${describeError(err)}`)
  } finally {
    grantsLoading.value = false
  }
}

async function createGrant() {
  if (!grantForm.resourceDomain.trim()) {
    feedback.push('info', '请填写资源域（resourceDomain）')
    return
  }
  creatingGrant.value = true
  try {
    const payload: CreateGrantRequest = {
      granteeType: grantForm.granteeType,
      resourceDomain: grantForm.resourceDomain.trim(),
      resourceScopeRef: grantForm.resourceScopeRef?.trim() || undefined,
      actionScope: grantForm.actionScope,
      destination: grantForm.destination?.trim() || null,
      expiresAt: grantForm.expiresAt || null
    }
    const created = await http.post<AuthGrant>('/api/v1/auth/grants', payload)
    grants.value = [created, ...grants.value]
    feedback.push('ok', '授权已签发')
  } catch (err) {
    feedback.push('error', `签发授权失败：${describeError(err)}`)
  } finally {
    creatingGrant.value = false
  }
}

async function revokeGrant(grant: AuthGrant) {
  if (!await requestGlassConfirmation('撤销授权', `确认立即撤销授权 ${grant.grantId}？撤销后相关 Agent/任务操作会立刻失败。`, '撤销')) return
  revokingId.value = grant.grantId
  try {
    const updated = await http.post<AuthGrant>(
      `/api/v1/auth/grants/${encodeURIComponent(grant.grantId)}/revoke`
    )
    const index = grants.value.findIndex((item) => item.grantId === grant.grantId)
    if (index >= 0) {
      grants.value[index] = updated
    }
    feedback.push('ok', '授权已撤销（立即生效）')
  } catch (err) {
    feedback.push('error', `撤销授权失败：${describeError(err)}`)
  } finally {
    revokingId.value = ''
  }
}

onMounted(async () => {
  await Promise.all([loadApprovals(), loadGrants()])
})
</script>

<template>
  <div class="xz-page">
    <PageHeader title="授权与审批" description="查看等待你确认的操作和历史决定。">
      <div class="xz-row">
        <span v-if="pendingCount" class="xz-pill warn">待处理 {{ pendingCount }}</span>
        <GlassSelect
          v-model="statusFilter"
          compact
          aria-label="审批状态筛选"
          :options="[
            { value: 'PENDING', label: '仅 PENDING' },
            { value: '', label: '全部状态' },
            { value: 'APPROVED', label: 'APPROVED' },
            { value: 'REJECTED', label: 'REJECTED' },
            { value: 'CONSUMED', label: 'CONSUMED' },
            { value: 'EXPIRED', label: 'EXPIRED' },
            { value: 'INVALIDATED', label: 'INVALIDATED' }
          ]"
          @change="loadApprovals"
        />
        <GlassRefresh type="button" class="xz-btn" :busy="approvalsLoading" @click="loadApprovals">
          {{ approvalsLoading ? '刷新中…' : '刷新' }}
        </GlassRefresh>
      </div>
    </PageHeader>

    <div class="xz-ui-desk xz-ui-desk--inbox">
      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>审批单</span>
        </div>

        <LoadingRows v-if="approvalsLoading && approvals.length === 0" label="正在加载审批单" />
        <div v-else-if="approvals.length === 0" class="xz-empty">当前没有符合条件的审批单</div>

        <div v-else class="approval-list">
          <article v-for="ticket in approvals" :key="ticket.approvalId" class="approval-card">
            <div class="approval-head">
              <div class="approval-title">
                <span class="xz-mono">{{ ticket.approvalId }}</span>
                <StatusPill :status="ticket.status" />
              </div>
              <span class="approval-expire">过期时间 {{ formatDateTime(ticket.expiresAt) }}</span>
            </div>

            <div class="approval-grid">
              <span class="approval-label">动作类型</span>
              <span class="approval-value xz-mono">{{ ticket.actionType }}</span>
              <span class="approval-label">目标</span>
              <span class="approval-value xz-mono">
                {{ ticket.targetId }}
                <template v-if="ticket.targetVersion !== null && ticket.targetVersion !== undefined">
                  · v{{ ticket.targetVersion }}
                </template>
              </span>
              <span class="approval-label">外发目标</span>
              <span class="approval-value">{{ ticket.destination || '无' }}</span>
              <span class="approval-label">影响摘要</span>
              <span class="approval-value">{{ ticket.impactSummary || '未提供' }}</span>
              <span class="approval-label">参数指纹</span>
              <span class="approval-value xz-mono">{{ ticket.canonicalParamsHash }}</span>
            </div>

            <div v-if="ticket.status === 'PENDING'" class="approval-actions">
              <input
                v-model="comments[ticket.approvalId]"
                class="xz-input"
                type="text"
                maxlength="500"
                placeholder="裁决备注（可选，≤500 字）"
              />
              <GlassButton
                type="button"
                class="xz-btn primary"
                :disabled="decidingId === ticket.approvalId"
                @click="decide(ticket, 'APPROVED')"
              >
                同意
              </GlassButton>
              <GlassButton
                type="button"
                class="xz-btn danger"
                :disabled="decidingId === ticket.approvalId"
                @click="decide(ticket, 'REJECTED')"
              >
                拒绝
              </GlassButton>
            </div>
            <div v-else class="approval-final">
              该审批单已结束（{{ ticket.status }}），后端将在执行时校验并消费指纹。
            </div>
          </article>
        </div>
      </GlassPanel>

      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>作用域授权</span>
        </div>

        <div class="grant-form">
          <label class="xz-label">
            <span>授权对象</span>
            <GlassSelect
              v-model="grantForm.granteeType"
              aria-label="授权对象"
              :options="[
                { value: 'AGENT', label: 'AGENT' },
                { value: 'TASK', label: 'TASK' },
                { value: 'MCP', label: 'MCP' }
              ]"
            />
          </label>
          <label class="xz-label">
            <span>资源域</span>
            <input v-model="grantForm.resourceDomain" class="xz-input" type="text" placeholder="KB / FILE" />
          </label>
          <label class="xz-label">
            <span>资源范围</span>
            <input v-model="grantForm.resourceScopeRef" class="xz-input" type="text" placeholder="kbb_xxx（可空）" />
          </label>
          <label class="xz-label">
            <span>动作</span>
            <GlassSelect
              v-model="grantForm.actionScope"
              aria-label="授权动作"
              :options="[
                { value: 'READ', label: 'READ' },
                { value: 'WRITE', label: 'WRITE' },
                { value: 'DELETE', label: 'DELETE' },
                { value: 'EXTERNAL_SEND', label: 'EXTERNAL_SEND' }
              ]"
            />
          </label>
          <label class="xz-label">
            <span>外发目的地</span>
            <input v-model="grantForm.destination" class="xz-input" type="text" placeholder="可空" />
          </label>
          <label class="xz-label">
            <span>过期时间</span>
            <input v-model="grantForm.expiresAt" class="xz-input" type="datetime-local" />
          </label>
          <GlassButton type="button" class="xz-btn primary grant-submit" :disabled="creatingGrant" @click="createGrant">
            {{ creatingGrant ? '签发中…' : '签发授权' }}
          </GlassButton>
        </div>

        <div v-if="grants.length === 0" class="xz-empty">
          {{ grantsLoading ? '加载中…' : '暂无授权记录' }}
        </div>
        <div v-else class="grant-table-scroll" tabindex="0" aria-label="授权记录表">
          <table class="xz-table">
            <thead>
              <tr>
                <th>授权 ID</th>
                <th>资源域</th>
                <th>动作</th>
                <th>状态</th>
                <th>版本</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="grant in grants" :key="grant.grantId">
                <td class="xz-mono">{{ grant.grantId }}</td>
                <td>
                  {{ grant.resourceDomain }}
                  <div v-if="grant.resourceScopeRef" class="xz-mono">{{ grant.resourceScopeRef }}</div>
                </td>
                <td>{{ grant.actionScope }}</td>
                <td><StatusPill :status="grant.status" /></td>
                <td>v{{ grant.grantVersion }}</td>
                <td>
                  <GlassButton
                    type="button"
                    class="xz-btn small danger"
                    :disabled="grant.status !== 'ACTIVE' || revokingId === grant.grantId"
                    @click="revokeGrant(grant)"
                  >
                    {{ revokingId === grant.grantId ? '撤销中…' : '立即撤销' }}
                  </GlassButton>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </GlassPanel>
    </div>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.filter-select {
  width: auto;
  min-width: 140px;
  padding: 4px 8px;
  font-size: 12px;
}

.approval-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.approval-card {
  border: 1px solid #b1c5f03b;
  border-radius: 9px;
  padding: 12px;
  background: #23324c;
}

.approval-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.approval-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  font-weight: 600;
  color: #f0f3ff;
}

.approval-expire {
  font-size: 11px;
  color: #afbdd9;
}

.approval-grid {
  display: grid;
  grid-template-columns: 80px minmax(0, 1fr);
  gap: 6px 10px;
  font-size: 12px;
}

.approval-label {
  color: #b8c5e3;
}

.approval-value {
  color: #f0f3ff;
  word-break: break-word;
}

.approval-actions {
  margin-top: 10px;
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.approval-actions .xz-input {
  flex: 1;
  min-width: 180px;
}

.approval-final {
  margin-top: 10px;
  font-size: 11px;
  color: #afbdd9;
}

.grant-form {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 140px), 1fr));
  gap: 10px;
  align-items: end;
  margin-bottom: 14px;
}

.grant-submit {
  height: 33px;
}

.grant-table-scroll { max-width: 100%; overflow-x: auto; }
.grant-form :is(.xz-input,.xz-select) { min-width: 0; width: 100%; }
</style>
