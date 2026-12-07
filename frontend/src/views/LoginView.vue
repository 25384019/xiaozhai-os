<script setup lang="ts">
import GlassButton from '@/components/xiaozhai-ui/GlassButton.vue'
import AsciiButterfly from '@/components/xiaozhai-ui/AsciiButterfly.vue'
import PrecisionSegmented from '@/components/xiaozhai-ui/PrecisionSegmented.vue'
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { http } from '@/api/http'
import type { LoginResponse, UserProfile } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import GlassToasts from '@/components/xiaozhai-ui/GlassToasts.vue'
import { describeError, useFeedback } from '@/components/biz/useFeedback'
import '@/components/biz/biz.css'

const router = useRouter()
const authStore = useAuthStore()
const feedback = useFeedback()

type Mode = 'login' | 'register'

const mode = ref<Mode>('login')
const submitting = ref(false)
const passwordVisible = ref(false)
const errorText = ref('')
const registeredHint = ref('')

const form = reactive({
  username: '',
  password: '',
  timezone: Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Shanghai',
  deviceLabel: 'Web 浏览器'
})

const submitLabel = computed(() => {
  if (submitting.value) return '处理中…'
  return mode.value === 'login' ? '登录' : '注册'
})

function switchMode(next: Mode) {
  if (mode.value === next) return
  mode.value = next
  passwordVisible.value = false
  errorText.value = ''
  registeredHint.value = ''
}

async function submit() {
  if (submitting.value) return
  const username = form.username.trim()
  if (username.length < 3) {
    errorText.value = '用户名至少 3 个字符'
    return
  }
  if (form.password.length < 8) {
    errorText.value = '密码至少 8 个字符'
    return
  }

  submitting.value = true
  errorText.value = ''
  registeredHint.value = ''

  try {
    if (mode.value === 'register') {
      const profile = await http.post<UserProfile>(
        '/api/v1/auth/register',
        { username, password: form.password, timezone: form.timezone },
        { skipAuth: true }
      )
      registeredHint.value = `账号 ${profile.username} 注册成功，请使用刚设置的密码登录。`
      mode.value = 'login'
      passwordVisible.value = false
      feedback.push('ok', '注册成功，请登录')
    } else {
      const result = await http.post<LoginResponse>(
        '/api/v1/auth/login',
        { username, password: form.password, deviceLabel: form.deviceLabel },
        { skipAuth: true }
      )
      authStore.setSession(result.accessToken, result.user)
      feedback.push('ok', `欢迎回来，${result.user.username}`)
      await router.replace('/workspace')
    }
  } catch (err) {
    errorText.value = describeError(err)
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  // 已登录用户访问 /login 直接回到工作台，避免重复登录
  if (authStore.isAuthenticated) {
    void router.replace('/workspace')
  }
})
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <AsciiButterfly />

      <div class="auth-panel">
        <header class="auth-heading">
          <h1>{{ mode === 'login' ? '欢迎回来' : '创建账号' }}</h1>
        </header>
        <div class="mode-tabs">
          <PrecisionSegmented
            :model-value="mode"
            :options="[{ value: 'login', label: '登录' }, { value: 'register', label: '注册' }]"
            label="账号操作"
            @update:model-value="switchMode"
          />
        </div>

        <form class="login-form" @submit.prevent="submit">
          <label class="field">
            <span>用户名</span>
            <input
              v-model="form.username"
              class="input"
              type="text"
              autocomplete="username"
              placeholder="3-64 位字符"
            />
          </label>

          <label class="field">
            <span>密码</span>
            <span class="password-field">
              <input
                v-model="form.password"
                class="input"
                :type="passwordVisible ? 'text' : 'password'"
                :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
                placeholder="至少 8 位"
              />
              <GlassButton type="button" class="password-toggle" :aria-pressed="passwordVisible" @click="passwordVisible = !passwordVisible">
                {{ passwordVisible ? '隐藏' : '显示' }}
              </GlassButton>
            </span>
          </label>

          <template v-if="mode === 'register'">
            <label class="field">
              <span>时区</span>
              <input v-model="form.timezone" class="input" type="text" placeholder="Asia/Shanghai" />
            </label>
            <p class="hint">注册后可用同一账号登录；每个账号的文件 / 知识库 / 记忆互相隔离。</p>
          </template>

          <template v-else>
            <label class="field">
              <span>设备标识（可选）</span>
              <input v-model="form.deviceLabel" class="input" type="text" placeholder="Web 浏览器" />
            </label>
          </template>

          <div v-if="errorText" class="error-box" role="alert">{{ errorText }}</div>
          <div v-if="registeredHint" class="ok-box" role="status">{{ registeredHint }}</div>

          <GlassButton type="submit" class="submit-btn" :disabled="submitting">{{ submitLabel }}</GlassButton>
        </form>
      </div>
    </div>

    <GlassToasts :items="feedback.items.value" @dismiss="feedback.dismiss" />
  </div>
</template>

<style scoped>
.login-page {
  --xz-ui-ink: #f3f6ff;
  --xz-ui-muted: #b5c6e6;
  --xz-ui-line: #dce5ff44;
  --xz-ui-glass: #172741ad;
  --xz-ui-accent: #d9e5ff;
  --xz-ui-accent-ink: #172948;
  --xz-motion-control: 140ms;
  color-scheme: dark;
  min-height: 100dvh;
  display: grid;
  box-sizing: border-box;
  place-items: center;
  padding: clamp(22px, 4vw, 64px);
  background:
    linear-gradient(147deg, transparent 28%, #b7c8ff44 28.2%, #728db02b 28.5%, transparent 46%),
    radial-gradient(ellipse at 3% 0%, #5b7398, transparent 56%),
    radial-gradient(ellipse at 100% 94%, #3d3d68, transparent 56%),
    #111b32;
}

.login-card {
  box-sizing: border-box;
  display: grid;
  grid-template-columns: minmax(0, 1.16fr) minmax(0, .84fr);
  width: min(100%, 1020px);
  gap: 12px;
  padding: 12px;
  border: 1px solid #dce5ff56;
  border-radius: 32px;
  background: linear-gradient(133deg, #bed2ff39, #7d96d219 72%, #bdadf123);
  backdrop-filter: blur(22px) saturate(115%);
  box-shadow: inset 0 1px #f4f6ff45, 0 30px 78px #06102088;
}

.auth-panel {
  display: grid;
  align-content: center;
  padding: clamp(20px, 3vw, 38px);
  color: var(--xz-ui-ink);
}

.auth-heading h1 {
  margin: 0 0 16px;
  font-size: clamp(25px, 3vw, 35px);
  letter-spacing: -.04em;
  line-height: 1.2;
}

.mode-tabs { margin-bottom: 18px; }
.login-form { display: grid; gap: 14px; }
.field { display: grid; gap: 6px; font-size: 13px; color: var(--xz-ui-muted); }

.input {
  box-sizing: border-box;
  width: 100%;
  height: 41px;
  padding: 0 11px;
  border: 1px solid var(--xz-ui-line);
  border-radius: 10px;
  color: var(--xz-ui-ink);
  background: #101f37bb;
  box-shadow: inset 0 1px 3px #060d1d52;
  font: inherit;
}

.input::placeholder { color: #a9b7d7; }
.input:autofill {
  -webkit-box-shadow: 0 0 0 1000px #172741 inset;
  -webkit-text-fill-color: #f3f6ff;
}

.password-field { position: relative; }
.password-field .input { padding-right: 66px; }
.password-toggle {
  position: absolute;
  right: 7px;
  inset-block: 6px;
  padding: 0 8px;
  color: #d3e2ff;
  font: inherit;
  cursor: pointer;
  border: 1px solid #dce5ff30;
  border-radius: 7px;
  background: #b3c6ec1a;
}

.hint { margin: -2px 0 0; color: var(--xz-ui-muted); font-size: 12px; }
.error-box, .ok-box { padding: 9px 11px; border: 1px solid; border-radius: 9px; font-size: 13px; }
.error-box { background: #633d5660; color: #ffd8e7; border-color: #edafce60; }
.ok-box { background: #69578455; color: #ede0ff; border-color: #cdb8ff60; }

.submit-btn {
  min-height: 43px;
  margin-top: 3px;
  border: 1px solid #e4eeffa6;
  border-radius: 11px;
  background: linear-gradient(150deg, #e7f0ff, #b9ccf5 70%, #c5c4f4);
  color: #172948;
  box-shadow: inset 0 1px #fff, 0 6px 16px #0d183d62;
  font: inherit;
  font-weight: 650;
  cursor: pointer;
  transition: transform 140ms cubic-bezier(.16, 1, .3, 1);
}

.submit-btn:active:not(:disabled) { transform: scale(.98); }
.submit-btn:disabled { opacity: .66; cursor: wait; }

.login-page :is(button, input):focus-visible {
  outline: 2px solid #d3dcff;
  outline-offset: 2px;
}

@media (prefers-reduced-motion: reduce) {
  .submit-btn:active:not(:disabled) { transform: none; }
}
</style>
