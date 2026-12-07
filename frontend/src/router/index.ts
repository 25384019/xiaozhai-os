import { createRouter, createWebHistory } from 'vue-router'
import WorkspaceShell from '@/layouts/WorkspaceShell.vue'

/**
 * 路由 path → 应用 appKey 的映射（仅覆盖「受应用启用开关控制」的页面）。
 *
 * 缺陷修复（P0 补全阶段，AC-CORE-001）：此前用户停用某应用后，仍可直接输入
 * URL 打开该页面（后端状态正确，但前端既不隐藏入口也无路由守卫）。
 * 这里补一层守卫：跳转前比对 {@code /auth/me} 返回的 enabledApps，
 * 若目标应用已停用则拦回工作台并提示。
 */
const ROUTE_APP_KEY: Record<string, string> = {
  '/kb': 'kb',
  '/chat': 'chat',
  '/files': 'files',
  '/tasks': 'tasks',
  '/approvals': 'approvals',
  '/memory': 'memory',
  '/music': 'music',
  '/timer': 'timer',
  '/calculator': 'calculator',
  '/extensions': 'extensions',
  '/audit': 'audit',
  '/settings': 'settings',
  '/providers': 'providers'
}

/**
 * XiaoZhaiOS P0 14 Core Pages Router
 */
const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue'),
      meta: { title: '登录与注册', public: true }
    },
    {
      path: '/',
      component: WorkspaceShell,
      redirect: '/workspace',
      children: [
        {
          path: 'workspace',
          name: 'workspace',
          component: () => import('@/views/WorkspaceHomeView.vue'),
          meta: { title: '工作台首页' }
        },
        {
          path: 'files',
          name: 'files',
          component: () => import('@/views/FilesView.vue'),
          meta: { title: '个人文件空间' }
        },
        {
          path: 'kb',
          name: 'kb',
          component: () => import('@/views/KbView.vue'),
          meta: { title: '知识库与笔记' }
        },
        {
          path: 'chat',
          name: 'chat',
          component: () => import('@/views/ChatView.vue'),
          meta: { title: 'AI 对话' }
        },
        {
          path: 'tasks',
          name: 'tasks',
          component: () => import('@/views/TasksView.vue'),
          meta: { title: '后台任务与 Agent' }
        },
        {
          path: 'approvals',
          name: 'approvals',
          component: () => import('@/views/ApprovalsView.vue'),
          meta: { title: '授权与高风险审批' }
        },
        {
          path: 'providers',
          name: 'providers',
          component: () => import('@/views/ProvidersView.vue'),
          meta: { title: '模型供应商配置' }
        },
        {
          path: 'memory',
          name: 'memory',
          component: () => import('@/views/MemoryView.vue'),
          meta: { title: '个人长期记忆' }
        },
        {
          path: 'extensions',
          name: 'extensions',
          component: () => import('@/views/ExtensionsView.vue'),
          meta: { title: '工具目录与开关' }
        },
        {
          path: 'music',
          name: 'music',
          component: () => import('@/views/MusicView.vue'),
          meta: { title: '个人音乐曲库' }
        },
        {
          path: 'timer',
          name: 'timer',
          component: () => import('@/views/TimerView.vue'),
          meta: { title: '番茄钟与倒计时' }
        },
        {
          // P0 补全（AC-TOOL-001）：计算器与单位换算，仅追加这一条，其余路由不动
          path: 'calculator',
          name: 'calculator',
          component: () => import('@/views/CalculatorView.vue'),
          meta: { title: '计算器与单位换算' }
        },
        {
          path: 'audit',
          name: 'audit',
          component: () => import('@/views/AuditView.vue'),
          meta: { title: '个人审计日志' }
        },
        {
          path: 'settings',
          name: 'settings',
          component: () => import('@/views/SettingsView.vue'),
          meta: { title: '账号配额与系统状态' }
        }
      ]
    }
  ]
})

/**
 * 应用停用守卫（AC-CORE-001）。
 *
 * 依据本地缓存的用户档 `enabledApps` 判断目标页面对应应用是否启用：
 * - 未登录 / 无缓存（首次直连深链）→ 放行，由页面自身处理鉴权，避免误拦；
 * - 应用在缓存中且**未**出现在 enabledApps → 拦回工作台。
 *
 * 这里只看本地缓存而不发请求，是为了不让每次导航都多一次 RTT；
 * 真正的权限边界仍由后端各接口把关（停用不改后端鉴权，只影响前端可达性）。
 * 缓存会在登录、以及工作台刷新概览时更新。
 */
router.beforeEach((to) => {
  const appKey = ROUTE_APP_KEY[to.path]
  if (!appKey) {
    return true
  }
  let enabledApps: string[] | null = null
  try {
    const raw = localStorage.getItem('xiaozhaios_user_profile')
    if (raw) {
      const profile = JSON.parse(raw) as { enabledApps?: string[] }
      enabledApps = Array.isArray(profile.enabledApps) ? profile.enabledApps : null
    }
  } catch {
    enabledApps = null
  }
  if (enabledApps && !enabledApps.includes(appKey)) {
    return { path: '/workspace', query: { disabledApp: appKey } }
  }
  return true
})

export default router
