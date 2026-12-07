<script setup lang="ts">
import GlassRefresh from '@/components/xiaozhai-ui/GlassRefresh.vue'
import GlassPanel from '@/components/xiaozhai-ui/GlassPanel.vue'
import PageHeader from '@/components/xiaozhai-ui/PageHeader.vue'
import { computed, onMounted, ref } from 'vue'
import { http } from '@/api/http'
import type { UserProfile } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import { formatBytes } from '@/components/biz/format'
import '@/components/biz/biz.css'

interface HealthResponse {
  status: string
  components?: Record<string, unknown>
}

const authStore = useAuthStore()
const feedback = useFeedback()

const profile = ref<UserProfile | null>(authStore.user)
const health = ref<HealthResponse | null>(null)
const loading = ref(false)
const healthLoading = ref(false)

const componentEntries = computed<Array<{ key: string; value: string }>>(() => {
  const components = health.value?.components ?? {}
  return Object.entries(components).map(([key, value]) => ({
    key,
    value: typeof value === 'object' && value !== null ? JSON.stringify(value) : String(value)
  }))
})

const quotaText = computed(() => formatBytes(profile.value?.quotaBytes ?? null))

async function loadProfile() {
  loading.value = true
  try {
    const result = await http.get<UserProfile>('/api/v1/auth/me')
    profile.value = result
    authStore.updateProfile(result)
  } catch (err) {
    feedback.push('error', `加载账号信息失败：${describeError(err)}`)
  } finally {
    loading.value = false
  }
}

async function loadHealth() {
  healthLoading.value = true
  try {
    // /sys/health 是公开接口（security: []），用于观察降级组件
    health.value = await http.get<HealthResponse>('/api/v1/sys/health', { skipAuth: true })
  } catch (err) {
    feedback.push('error', `系统健康检查失败：${describeError(err)}`)
  } finally {
    healthLoading.value = false
  }
}

function refreshAll() {
  void loadProfile()
  void loadHealth()
}

onMounted(refreshAll)
</script>

<template>
  <div class="xz-page">
    <PageHeader title="账号与系统" description="查看个人资料、配额和系统状态。">
      <GlassRefresh type="button" class="xz-btn" :busy="loading || healthLoading" @click="refreshAll">
        刷新
      </GlassRefresh>
    </PageHeader>

    <div class="settings-columns">
      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>账号信息</span>
          <small>{{ loading ? '加载中…' : '实时' }}</small>
        </div>
        <div v-if="!profile" class="xz-empty">暂无账号信息</div>
        <dl v-else class="info-list">
          <div class="info-row">
            <dt>用户 ID</dt>
            <dd class="xz-mono">{{ profile.userId }}</dd>
          </div>
          <div class="info-row">
            <dt>用户名</dt>
            <dd>{{ profile.username }}</dd>
          </div>
          <div class="info-row">
            <dt>角色</dt>
            <dd>
              <span class="xz-pill" :class="profile.role === 'ADMIN' ? 'warn' : 'info'">
                {{ profile.role }}
              </span>
            </dd>
          </div>
          <div class="info-row">
            <dt>时区</dt>
            <dd>{{ profile.timezone || '未设置' }}</dd>
          </div>
          <div class="info-row">
            <dt>存储配额</dt>
            <dd>{{ quotaText }}</dd>
          </div>
          <div class="info-row">
            <dt>登录状态</dt>
            <dd>{{ authStore.isAuthenticated ? '已登录' : '未登录' }}</dd>
          </div>
        </dl>

        <div class="xz-divider" />

        <div class="xz-panel-title">
          <span>已启用应用</span>
          <small>{{ profile?.enabledApps?.length ?? 0 }} 个</small>
        </div>
        <div v-if="!profile?.enabledApps?.length" class="xz-empty">暂无已启用应用</div>
        <div v-else class="app-tags">
          <span v-for="appKey in profile.enabledApps" :key="appKey" class="xz-pill info">
            {{ appKey }}
          </span>
        </div>
      </GlassPanel>

      <GlassPanel class="xz-panel">
        <div class="xz-panel-title">
          <span>系统健康</span>
          <small>{{ healthLoading ? '检查中…' : '服务状态' }}</small>
        </div>
        <div v-if="!health" class="xz-empty">暂无健康检查结果</div>
        <template v-else>
          <div class="health-head">
            <span class="health-label">整体状态</span>
            <span class="xz-pill" :class="health.status === 'UP' ? 'ok' : 'warn'">{{ health.status }}</span>
          </div>
          <div v-if="componentEntries.length === 0" class="xz-empty">后端未返回组件明细</div>
          <table v-else class="xz-table">
            <thead>
              <tr>
                <th>组件</th>
                <th>状态</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="entry in componentEntries" :key="entry.key">
                <td>{{ entry.key }}</td>
                <td class="xz-mono">{{ entry.value }}</td>
              </tr>
            </tbody>
          </table>
        </template>

        <div class="xz-divider" />
        <p class="tip">
          若后端数据库 / 向量索引等依赖处于降级状态，会在这里以 DEGRADED 呈现；前端不会隐藏该信息。
        </p>
      </GlassPanel>
    </div>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.settings-columns {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.info-list {
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.info-row {
  display: flex;
  align-items: baseline;
  gap: 12px;
  padding: 8px 2px;
  border-bottom: 1px solid #233452;
}

.info-row dt {
  width: 90px;
  flex: none;
  font-size: 12px;
  color: #b8c5e3;
}

.info-row dd {
  margin: 0;
  font-size: 13px;
  color: #f0f3ff;
  word-break: break-all;
}

.app-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.health-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.health-label {
  font-size: 12px;
  color: #b8c5e3;
}

.tip {
  margin: 0;
  font-size: 11px;
  color: #afbdd9;
  line-height: 1.7;
}
</style>
