<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import GlobalAudioPlayer from '@/components/GlobalAudioPlayer.vue'
import GlassCommandPalette from '@/components/xiaozhai-ui/GlassCommandPalette.vue'
import GlowingThemeSwitch from '@/components/xiaozhai-ui/GlowingThemeSwitch.vue'
import ProximityDock from '@/components/xiaozhai-ui/ProximityDock.vue'
import DraggableSidebar from '@/components/xiaozhai-ui/DraggableSidebar.vue'
import { useAuthStore } from '@/stores/auth'
import '@/styles/xiaozhai-ui.css'

const router = useRouter()
const route = useRoute()
const expandedPlayer = ref(false)
const sidebarCollapsed = ref(false)
const palette = ref<InstanceType<typeof GlassCommandPalette>>()
const navRef = ref<HTMLElement | null>(null)
const navLens = ref({ y: 0, h: 36, o: 0 })
let hoveredLink: HTMLElement | null = null

const dockItems = [
  { path: '/workspace', label: '工作台', glyph: '⌂' },
  { path: '/chat', label: 'AI 对话', glyph: '✦' },
  { path: '/kb', label: '知识库', glyph: '▤' },
  { path: '/tasks', label: '任务', glyph: '✓' },
  { path: '/music', label: '音乐', glyph: '♫' },
  { path: '/settings', label: '设置', glyph: '⚙' }
]
const authStore = useAuthStore()

const navGroups = [
  {
    label: '工作空间',
    links: [
      { path: '/workspace', label: '工作台', glyph: '⌂' },
      { path: '/chat', label: 'AI 对话', glyph: '✦' },
      { path: '/tasks', label: '任务与 Agent', glyph: '✓' },
      { path: '/kb', label: '知识库与笔记', glyph: '▤' },
      { path: '/files', label: '文件空间', glyph: '▱' },
      { path: '/memory', label: '长期记忆', glyph: '◎' }
    ]
  },
  {
    label: '个人工具',
    links: [
      { path: '/extensions', label: '工具目录', glyph: '⊞' },
      { path: '/music', label: '音乐中心', glyph: '♫' },
      { path: '/calculator', label: '计算器与换算', glyph: '＝' },
      { path: '/timer', label: '番茄钟计时', glyph: '◷' }
    ]
  },
  {
    label: '系统',
    links: [
      { path: '/approvals', label: '授权与审批', glyph: '◇' },
      { path: '/providers', label: '模型供应商', glyph: '▥' },
      { path: '/audit', label: '审计日志', glyph: '≡' },
      { path: '/settings', label: '账号与系统', glyph: '⚙' }
    ]
  }
]

function routeEnabled(path: string) {
  const apps = authStore.user?.enabledApps
  return path === '/workspace' || !apps || apps.includes(path.slice(1))
}

const visibleGroups = computed(() =>
  navGroups
    .map((group) => ({
      ...group,
      links: group.links.filter((item) => routeEnabled(item.path))
    }))
    .filter((group) => group.links.length)
)

const commands = computed(() =>
  visibleGroups.value.flatMap((group) => group.links.map((item) => ({ ...item, group: group.label })))
)
const visibleDock = computed(() => dockItems.filter((item) => routeEnabled(item.path)))
const isImmersiveRoute = computed(() => route.name === 'chat')

function syncLens(target?: HTMLElement | null) {
  const nav = navRef.value
  if (!nav) return
  const el = target ?? (nav.querySelector('.nav-link.active') as HTMLElement | null)
  if (!el) {
    navLens.value = { ...navLens.value, o: 0 }
    return
  }
  navLens.value = { y: el.offsetTop, h: el.offsetHeight, o: 1 }
}

function onNavOver(e: PointerEvent) {
  const link = (e.target as HTMLElement | null)?.closest('.nav-link') as HTMLElement | null
  if (link) {
    hoveredLink = link
    syncLens(link)
  }
}

function onNavLeave() {
  hoveredLink = null
  syncLens(null)
}

watch(
  () => [route.path, sidebarCollapsed.value],
  async () => {
    await nextTick()
    syncLens(hoveredLink)
  }
)

onMounted(async () => {
  await nextTick()
  syncLens(null)
})

async function handleLogout() {
  authStore.clearSession()
  await router.push('/login')
}
</script>

<template>
  <div class="workspace-shell" :class="{ 'is-collapsed': sidebarCollapsed }">
    <div class="xz-wall" aria-hidden="true" />
    <div class="xz-lightwall" aria-hidden="true" />
    <div class="shell-body">
      <DraggableSidebar v-model:collapsed="sidebarCollapsed">
        <RouterLink class="brand" to="/workspace" title="XiaoZhaiOS · 个人工作空间">
          <span class="brand-icon" aria-hidden="true">✳</span>
          <span v-if="!sidebarCollapsed" class="brand-text">
            <span class="brand-title">XiaoZhaiOS</span>
            <span class="brand-sub">GLASS WORKSPACE</span>
          </span>
        </RouterLink>

        <nav
          ref="navRef"
          class="nav-list"
          aria-label="主导航"
          :style="{
            '--nav-y': navLens.y + 'px',
            '--nav-h': navLens.h + 'px',
            '--nav-o': navLens.o
          }"
          @pointerover="onNavOver"
          @pointerleave="onNavLeave"
        >
          <div v-for="group in visibleGroups" :key="group.label" class="nav-group">
            <span v-if="!sidebarCollapsed" class="nav-label">{{ group.label }}</span>
            <RouterLink
              v-for="item in group.links"
              :key="item.path"
              :to="item.path"
              class="nav-link"
              active-class="active"
              :title="item.label"
            >
              <span class="nav-glyph" aria-hidden="true">{{ item.glyph }}</span>
              <span v-if="!sidebarCollapsed" class="nav-text">{{ item.label }}</span>
            </RouterLink>
          </div>
        </nav>

        <RouterLink v-if="routeEnabled('/settings')" class="profile" to="/settings" :title="authStore.user?.username || '访客'">
          <span class="profile-avatar" aria-hidden="true">{{ (authStore.user?.username || '宅').slice(0, 1) }}</span>
          <span v-if="!sidebarCollapsed" class="profile-name">{{ authStore.user?.username || '访客' }}</span>
        </RouterLink>
      </DraggableSidebar>

      <div class="shell-main">
        <header class="shell-topbar">
          <div class="topbar-left">
            <button
              type="button"
              class="xz-tool"
              :aria-expanded="!sidebarCollapsed"
              aria-label="收起或展开侧边栏"
              title="收起 / 展开侧栏"
              @click="sidebarCollapsed = !sidebarCollapsed"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <rect x="3" y="4" width="18" height="16" rx="3" />
                <path d="M9 4v16" />
              </svg>
            </button>
            <div class="topbar-title">
              <RouterLink to="/workspace">个人空间</RouterLink>
              <span class="crumb-sep" aria-hidden="true">/</span>
              <span class="crumb-cur">{{ $route.meta.title || 'XiaoZhaiOS' }}</span>
            </div>
          </div>

          <div class="topbar-user">
            <button
              type="button"
              class="xz-tool xz-search-tool"
              aria-keyshortcuts="Control+k"
              title="搜索应用 (Ctrl / ⌘ + K)"
              @click="palette?.open()"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true">
                <circle cx="11" cy="11" r="7" />
                <path d="m20 20-3.5-3.5" />
              </svg>
              <span>搜索</span>
              <kbd>⌘K</kbd>
            </button>
            <button
              v-if="route.name !== 'music'"
              type="button"
              class="xz-tool"
              :aria-expanded="expandedPlayer || route.name === 'music'"
              aria-controls="desktop-player"
              @click="expandedPlayer = !expandedPlayer"
            >
              {{ expandedPlayer ? '收起播放器' : '播放器' }}
            </button>
            <GlowingThemeSwitch />
            <button type="button" class="xz-tool" @click="handleLogout">退出登录</button>
          </div>
        </header>

        <main class="shell-content" :class="{ 'is-immersive': isImmersiveRoute, 'has-dock': route.name === 'workspace' }">
          <RouterView v-slot="{ Component, route: viewRoute }">
            <component :is="Component" :key="viewRoute.path" />
          </RouterView>
        </main>
        <ProximityDock v-if="route.name === 'workspace'" :items="visibleDock" />
      </div>
    </div>

    <GlassCommandPalette ref="palette" :items="commands" @navigate="router.push($event)" />

    <!-- 全局单例音频播放器：置于 router-view 之外，路由切换不中断播放 -->
    <GlobalAudioPlayer id="desktop-player" v-show="expandedPlayer || route.name === 'music'" />
  </div>
</template>

<style scoped>
.workspace-shell {
  position: relative;
  isolation: isolate;
  display: flex;
  flex-direction: column;
  height: 100dvh;
  padding: 12px;
  gap: 10px;
  overflow: hidden;
  background: transparent;
}

/* 1:1 Diagonal Emerald Glass Wallpapers from XiaoZhaiOS-glass-workspace.html */
.xz-wall {
  position: fixed;
  inset: 0;
  z-index: -2;
  background:
    radial-gradient(ellipse at 15% -5%, #759ca6 0%, transparent 41%),
    radial-gradient(ellipse at 92% 26%, #36596e 0%, transparent 49%),
    linear-gradient(144deg, #264c59, #102936 50%, #10212a 78%, #20463f);
  overflow: hidden;
  pointer-events: none;
}

.xz-wall::before,
.xz-wall::after {
  content: '';
  position: absolute;
  width: 145vw;
  height: 64vh;
  border-radius: 48% 52% 42% 58%;
  transform: rotate(-25deg);
  filter: blur(1px);
  box-shadow: inset 0 2px 3px #cafff57a, 0 -18px 65px #9cf5d625;
}

.xz-wall::before {
  left: -39%;
  top: 21%;
  background: linear-gradient(180deg, #b4e3db77, #5c939c50 16%, #2a677a5c 34%, #0e354a 66%, #102b3a);
}

.xz-wall::after {
  right: -43%;
  bottom: -22%;
  transform: rotate(-30deg);
  background: linear-gradient(170deg, #699eaa99, #35667685 13%, #214a5a 39%, #142d3a 75%);
}

.xz-lightwall {
  position: fixed;
  inset: 0;
  z-index: -1;
  background:
    radial-gradient(ellipse at 6% 0%, #d2f1ef, transparent 54%),
    radial-gradient(ellipse at 100% 25%, #b9cddd, transparent 48%),
    linear-gradient(145deg, #a1bcc6, #e5eeed 70%, #adcfc4);
  opacity: 1;
  transition: opacity 420ms ease;
  pointer-events: none;
  overflow: hidden;
}

.xz-lightwall::before {
  content: '';
  position: absolute;
  left: -35%;
  top: 22%;
  width: 145vw;
  height: 56vh;
  border-radius: 48% 52% 42% 58%;
  transform: rotate(-25deg);
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.56), rgba(188, 226, 224, 0.22) 22%, transparent 65%);
  box-shadow: inset 0 2px 3px rgba(255, 255, 255, 0.85);
}

:root[data-xz-theme='dark'] .xz-lightwall {
  opacity: 0;
}

.shell-body {
  display: flex;
  flex: 1;
  gap: 10px;
  min-height: 0;
}

.brand {
  display: flex;
  gap: 12px;
  align-items: center;
  padding: 13px 16px 12px;
  border-bottom: 1px solid var(--line);
  text-decoration: none;
  color: var(--ink);
  white-space: nowrap;
  overflow: hidden;
}

.is-collapsed .brand {
  justify-content: center;
  padding: 18px 8px 16px;
}

.brand-icon {
  flex: none;
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  border: 1px solid var(--border);
  border-radius: 11px;
  background: var(--lens);
  box-shadow: var(--lens-shadow);
  color: var(--accent-ink);
  font-size: 21px;
  line-height: 1;
}

.brand-title {
  display: block;
  font-size: 15.5px;
  font-weight: 750;
  letter-spacing: -0.4px;
  color: var(--ink);
}

.brand-sub {
  display: block;
  margin-top: 2px;
  color: var(--muted);
  font-size: 10px;
  letter-spacing: 0.9px;
}

.nav-list {
  position: relative;
  isolation: isolate;
  flex: 1;
  overflow-y: auto;
  padding: 10px 9px 14px;
  mask-image: linear-gradient(to bottom, #000 0%, #000 calc(100% - 14px), transparent 100%);
  -webkit-mask-image: linear-gradient(to bottom, #000 0%, #000 calc(100% - 14px), transparent 100%);
}

.nav-list::before {
  content: '';
  position: absolute;
  pointer-events: none;
  z-index: -1;
  left: 9px;
  right: 9px;
  top: 0;
  height: var(--nav-h, 36px);
  transform: translateY(var(--nav-y, 10px));
  opacity: var(--nav-o, 0);
  background: linear-gradient(120deg, rgba(255, 255, 255, 0.22) 0%, transparent 40%, rgba(153, 217, 226, 0.16) 100%), var(--lens);
  border: 1px solid var(--accent-line);
  border-radius: 11px;
  box-shadow: var(--lens-shadow);
  backdrop-filter: blur(10px) saturate(125%);
  transition: transform 240ms cubic-bezier(.18, .8, .25, 1), height 180ms ease, opacity 150ms ease;
}

.nav-group {
  display: grid;
  gap: 1px;
  margin-bottom: 5px;
}

.nav-label {
  padding: 3px 10px 2px;
  color: var(--muted);
  font-size: 10.5px;
  font-weight: 600;
  letter-spacing: 0.05em;
}

.nav-link {
  position: relative;
  display: flex;
  align-items: center;
  gap: 11px;
  height: 33px;
  padding: 0 11px;
  border-radius: 10px;
  color: var(--secondary);
  text-decoration: none;
  font-size: 13px;
  font-weight: 500;
  white-space: nowrap;
  overflow: hidden;
  transition: color 160ms ease;
}

.is-collapsed .nav-link {
  justify-content: center;
  padding: 0;
}

.nav-glyph {
  width: 19px;
  text-align: center;
  font-size: 15px;
  color: var(--nav-icon);
  flex: none;
  transition: color 160ms ease;
}

.nav-link:hover,
.nav-link.active {
  color: var(--ink);
  font-weight: 600;
}

.nav-link:hover .nav-glyph,
.nav-link.active .nav-glyph {
  color: var(--accent-ink);
}

.nav-link.active::after {
  content: '';
  position: absolute;
  left: 2px;
  width: 2.5px;
  height: 16px;
  border-radius: 2px;
  background: var(--accent);
  opacity: 0.88;
}

.profile {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 11px 13px;
  border-top: 1px solid var(--line);
  color: var(--ink);
  text-decoration: none;
  font-size: 13px;
  font-weight: 550;
}

.is-collapsed .profile {
  justify-content: center;
  padding: 11px 8px;
}

.profile-avatar {
  flex: none;
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: 10px;
  border: 1px solid var(--border);
  background: var(--lens);
  box-shadow: var(--lens-shadow);
  color: var(--accent-ink);
  font-weight: 700;
  font-size: 13px;
}

.profile-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* Transparent Main Stage (lets diagonal emerald wallpaper shine directly behind cards) */
.shell-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background: transparent;
  overflow: hidden;
}

.shell-topbar {
  height: 50px;
  min-height: 50px;
  padding: 0 18px;
  background: transparent;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.topbar-title {
  display: flex;
  gap: 8px;
  align-items: center;
  font-size: 13.5px;
  font-weight: 600;
  color: var(--secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.topbar-title a {
  color: var(--muted);
  text-decoration: none;
}

.topbar-title a:hover {
  color: var(--accent-ink);
}

.crumb-sep {
  color: var(--faint);
}

.crumb-cur {
  color: var(--ink);
}

.topbar-user {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.xz-tool {
  height: 34px;
  min-width: 34px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 0 11px;
  background: var(--soft);
  border: 1px solid var(--line);
  border-radius: 10px;
  color: var(--secondary);
  font-size: 12px;
  font-weight: 550;
  cursor: pointer;
  transition: background-color 160ms ease, border-color 160ms ease, color 160ms ease, transform 140ms var(--ease);
}

.xz-tool svg {
  width: 16px;
  height: 16px;
}

.xz-tool kbd {
  font-size: 10px;
  font-family: inherit;
  color: var(--muted);
  padding: 1px 4px;
  border: 1px solid var(--line);
  border-radius: 5px;
}

@media (hover: hover) {
  .xz-tool:hover {
    background: var(--accent-soft);
    border-color: var(--accent-line);
    color: var(--ink);
  }
}

.xz-tool:active {
  transform: scale(0.96);
}

.shell-content {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
  overscroll-behavior: contain;
  padding: 8px 18px 24px;
}

.shell-content > * {
  animation: route-reveal var(--dur-2, 220ms) var(--ease-out, cubic-bezier(.16, 1, .3, 1)) both;
}

.shell-content.has-dock {
  padding-bottom: 92px;
}

.shell-content.is-immersive {
  padding: 0;
  margin: 0 6px 2px;
  border-radius: 22px;
  border: 1px solid var(--line);
  box-shadow: var(--glass-shadow);
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

@media (prefers-reduced-motion: reduce) {
  .nav-list::before {
    transition: none;
  }
  .xz-tool:active {
    transform: none;
  }
}
</style>
