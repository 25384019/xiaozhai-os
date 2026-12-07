<script setup lang="ts">
// XiaoZhaiOS Glass Integrated · Glowing Pixel Sun/Moon Theme Switch
import { onMounted, ref } from 'vue'

const THEME_KEY = 'xz_glass_theme'
const theme = ref<'light' | 'dark'>('light')

function applyTheme(next: 'light' | 'dark', persist = true) {
  theme.value = next
  document.documentElement.dataset.xzTheme = next
  if (persist) {
    try {
      localStorage.setItem(THEME_KEY, next)
    } catch {
      // ignore storage errors
    }
  }
}

function toggle() {
  applyTheme(theme.value === 'dark' ? 'light' : 'dark')
}

onMounted(() => {
  let saved: string | null = null
  try {
    saved = localStorage.getItem(THEME_KEY)
  } catch {
    saved = null
  }
  const initial: 'light' | 'dark' =
    saved === 'dark' || saved === 'light'
      ? saved
      : document.documentElement.dataset.xzTheme === 'dark'
        ? 'dark'
        : 'light'
  applyTheme(initial, false)
})
</script>

<template>
  <button
    type="button"
    class="xz-theme-switch"
    role="switch"
    :aria-checked="theme === 'dark'"
    :aria-label="theme === 'dark' ? '切换浅色青雾模式' : '切换深色海松模式'"
    :title="theme === 'dark' ? '切换浅色青雾模式' : '切换深色海松模式'"
    @click="toggle"
  >
    <span class="xz-knob" aria-hidden="true">
      <span class="xz-knob-night" />
      <span class="xz-rim xz-rim-sun" />
      <span class="xz-rim xz-rim-moon" />
      <span class="xz-celestial xz-sun">
        <svg viewBox="0 0 21 21" fill="currentColor" shape-rendering="crispEdges">
          <rect x="10.08" y="2.08" width=".84" height=".84" />
          <rect x="10.08" y="3.08" width=".84" height=".84" />
          <rect x="5.08" y="5.08" width=".84" height=".84" />
          <rect x="15.08" y="5.08" width=".84" height=".84" />
          <rect x="9.08" y="6.08" width=".84" height=".84" />
          <rect x="10.08" y="6.08" width=".84" height=".84" />
          <rect x="11.08" y="6.08" width=".84" height=".84" />
          <rect x="8.08" y="7.08" width=".84" height=".84" />
          <rect x="9.08" y="7.08" width=".84" height=".84" />
          <rect x="10.08" y="7.08" width=".84" height=".84" />
          <rect x="11.08" y="7.08" width=".84" height=".84" />
          <rect x="12.08" y="7.08" width=".84" height=".84" />
          <rect x="7.08" y="8.08" width=".84" height=".84" />
          <rect x="8.08" y="8.08" width=".84" height=".84" />
          <rect x="9.08" y="8.08" width=".84" height=".84" />
          <rect x="10.08" y="8.08" width=".84" height=".84" />
          <rect x="11.08" y="8.08" width=".84" height=".84" />
          <rect x="12.08" y="8.08" width=".84" height=".84" />
          <rect x="13.08" y="8.08" width=".84" height=".84" />
          <rect x="6.08" y="9.08" width=".84" height=".84" />
          <rect x="7.08" y="9.08" width=".84" height=".84" />
          <rect x="8.08" y="9.08" width=".84" height=".84" />
          <rect x="9.08" y="9.08" width=".84" height=".84" />
          <rect x="10.08" y="9.08" width=".84" height=".84" />
          <rect x="11.08" y="9.08" width=".84" height=".84" />
          <rect x="12.08" y="9.08" width=".84" height=".84" />
          <rect x="13.08" y="9.08" width=".84" height=".84" />
          <rect x="14.08" y="9.08" width=".84" height=".84" />
          <rect x="2.08" y="10.08" width=".84" height=".84" />
          <rect x="3.08" y="10.08" width=".84" height=".84" />
          <rect x="6.08" y="10.08" width=".84" height=".84" />
          <rect x="7.08" y="10.08" width=".84" height=".84" />
          <rect x="8.08" y="10.08" width=".84" height=".84" />
          <rect x="9.08" y="10.08" width=".84" height=".84" />
          <rect x="10.08" y="10.08" width=".84" height=".84" />
          <rect x="11.08" y="10.08" width=".84" height=".84" />
          <rect x="12.08" y="10.08" width=".84" height=".84" />
          <rect x="13.08" y="10.08" width=".84" height=".84" />
          <rect x="14.08" y="10.08" width=".84" height=".84" />
          <rect x="17.08" y="10.08" width=".84" height=".84" />
          <rect x="18.08" y="10.08" width=".84" height=".84" />
          <rect x="6.08" y="11.08" width=".84" height=".84" />
          <rect x="7.08" y="11.08" width=".84" height=".84" />
          <rect x="8.08" y="11.08" width=".84" height=".84" />
          <rect x="9.08" y="11.08" width=".84" height=".84" />
          <rect x="10.08" y="11.08" width=".84" height=".84" />
          <rect x="11.08" y="11.08" width=".84" height=".84" />
          <rect x="12.08" y="11.08" width=".84" height=".84" />
          <rect x="13.08" y="11.08" width=".84" height=".84" />
          <rect x="14.08" y="11.08" width=".84" height=".84" />
          <rect x="7.08" y="12.08" width=".84" height=".84" />
          <rect x="8.08" y="12.08" width=".84" height=".84" />
          <rect x="9.08" y="12.08" width=".84" height=".84" />
          <rect x="10.08" y="12.08" width=".84" height=".84" />
          <rect x="11.08" y="12.08" width=".84" height=".84" />
          <rect x="12.08" y="12.08" width=".84" height=".84" />
          <rect x="13.08" y="12.08" width=".84" height=".84" />
          <rect x="8.08" y="13.08" width=".84" height=".84" />
          <rect x="9.08" y="13.08" width=".84" height=".84" />
          <rect x="10.08" y="13.08" width=".84" height=".84" />
          <rect x="11.08" y="13.08" width=".84" height=".84" />
          <rect x="12.08" y="13.08" width=".84" height=".84" />
          <rect x="9.08" y="14.08" width=".84" height=".84" />
          <rect x="10.08" y="14.08" width=".84" height=".84" />
          <rect x="11.08" y="14.08" width=".84" height=".84" />
          <rect x="5.08" y="15.08" width=".84" height=".84" />
          <rect x="15.08" y="15.08" width=".84" height=".84" />
          <rect x="10.08" y="17.08" width=".84" height=".84" />
          <rect x="10.08" y="18.08" width=".84" height=".84" />
        </svg>
      </span>
      <span class="xz-celestial xz-moon">
        <svg viewBox="0 0 21 21" fill="currentColor" shape-rendering="crispEdges">
          <rect x="15.08" y="3.08" width=".84" height=".84" />
          <rect x="14.08" y="4.08" width=".84" height=".84" />
          <rect x="15.08" y="4.08" width=".84" height=".84" />
          <rect x="16.08" y="4.08" width=".84" height=".84" />
          <rect x="6.08" y="5.08" width=".84" height=".84" />
          <rect x="7.08" y="5.08" width=".84" height=".84" />
          <rect x="15.08" y="5.08" width=".84" height=".84" />
          <rect x="5.08" y="6.08" width=".84" height=".84" />
          <rect x="6.08" y="6.08" width=".84" height=".84" />
          <rect x="4.08" y="7.08" width=".84" height=".84" />
          <rect x="5.08" y="7.08" width=".84" height=".84" />
          <rect x="6.08" y="7.08" width=".84" height=".84" />
          <rect x="3.08" y="8.08" width=".84" height=".84" />
          <rect x="4.08" y="8.08" width=".84" height=".84" />
          <rect x="5.08" y="8.08" width=".84" height=".84" />
          <rect x="6.08" y="8.08" width=".84" height=".84" />
          <rect x="3.08" y="9.08" width=".84" height=".84" />
          <rect x="4.08" y="9.08" width=".84" height=".84" />
          <rect x="5.08" y="9.08" width=".84" height=".84" />
          <rect x="6.08" y="9.08" width=".84" height=".84" />
          <rect x="18.08" y="9.08" width=".84" height=".84" />
          <rect x="3.08" y="10.08" width=".84" height=".84" />
          <rect x="4.08" y="10.08" width=".84" height=".84" />
          <rect x="5.08" y="10.08" width=".84" height=".84" />
          <rect x="6.08" y="10.08" width=".84" height=".84" />
          <rect x="17.08" y="10.08" width=".84" height=".84" />
          <rect x="18.08" y="10.08" width=".84" height=".84" />
          <rect x="19.08" y="10.08" width=".84" height=".84" />
          <rect x="2.08" y="11.08" width=".84" height=".84" />
          <rect x="3.08" y="11.08" width=".84" height=".84" />
          <rect x="4.08" y="11.08" width=".84" height=".84" />
          <rect x="5.08" y="11.08" width=".84" height=".84" />
          <rect x="6.08" y="11.08" width=".84" height=".84" />
          <rect x="7.08" y="11.08" width=".84" height=".84" />
          <rect x="18.08" y="11.08" width=".84" height=".84" />
          <rect x="3.08" y="12.08" width=".84" height=".84" />
          <rect x="4.08" y="12.08" width=".84" height=".84" />
          <rect x="5.08" y="12.08" width=".84" height=".84" />
          <rect x="6.08" y="12.08" width=".84" height=".84" />
          <rect x="7.08" y="12.08" width=".84" height=".84" />
          <rect x="3.08" y="13.08" width=".84" height=".84" />
          <rect x="4.08" y="13.08" width=".84" height=".84" />
          <rect x="5.08" y="13.08" width=".84" height=".84" />
          <rect x="6.08" y="13.08" width=".84" height=".84" />
          <rect x="7.08" y="13.08" width=".84" height=".84" />
          <rect x="8.08" y="13.08" width=".84" height=".84" />
          <rect x="9.08" y="13.08" width=".84" height=".84" />
          <rect x="15.08" y="13.08" width=".84" height=".84" />
          <rect x="3.08" y="14.08" width=".84" height=".84" />
          <rect x="4.08" y="14.08" width=".84" height=".84" />
          <rect x="5.08" y="14.08" width=".84" height=".84" />
          <rect x="6.08" y="14.08" width=".84" height=".84" />
          <rect x="7.08" y="14.08" width=".84" height=".84" />
          <rect x="8.08" y="14.08" width=".84" height=".84" />
          <rect x="9.08" y="14.08" width=".84" height=".84" />
          <rect x="10.08" y="14.08" width=".84" height=".84" />
          <rect x="11.08" y="14.08" width=".84" height=".84" />
          <rect x="12.08" y="14.08" width=".84" height=".84" />
          <rect x="13.08" y="14.08" width=".84" height=".84" />
          <rect x="14.08" y="14.08" width=".84" height=".84" />
          <rect x="15.08" y="14.08" width=".84" height=".84" />
          <rect x="4.08" y="15.08" width=".84" height=".84" />
          <rect x="5.08" y="15.08" width=".84" height=".84" />
          <rect x="6.08" y="15.08" width=".84" height=".84" />
          <rect x="7.08" y="15.08" width=".84" height=".84" />
          <rect x="8.08" y="15.08" width=".84" height=".84" />
          <rect x="9.08" y="15.08" width=".84" height=".84" />
          <rect x="10.08" y="15.08" width=".84" height=".84" />
          <rect x="11.08" y="15.08" width=".84" height=".84" />
          <rect x="12.08" y="15.08" width=".84" height=".84" />
          <rect x="13.08" y="15.08" width=".84" height=".84" />
          <rect x="14.08" y="15.08" width=".84" height=".84" />
          <rect x="5.08" y="16.08" width=".84" height=".84" />
          <rect x="6.08" y="16.08" width=".84" height=".84" />
          <rect x="7.08" y="16.08" width=".84" height=".84" />
          <rect x="8.08" y="16.08" width=".84" height=".84" />
          <rect x="9.08" y="16.08" width=".84" height=".84" />
          <rect x="10.08" y="16.08" width=".84" height=".84" />
          <rect x="11.08" y="16.08" width=".84" height=".84" />
          <rect x="12.08" y="16.08" width=".84" height=".84" />
          <rect x="13.08" y="16.08" width=".84" height=".84" />
          <rect x="6.08" y="17.08" width=".84" height=".84" />
          <rect x="7.08" y="17.08" width=".84" height=".84" />
          <rect x="8.08" y="17.08" width=".84" height=".84" />
          <rect x="9.08" y="17.08" width=".84" height=".84" />
          <rect x="10.08" y="17.08" width=".84" height=".84" />
          <rect x="11.08" y="17.08" width=".84" height=".84" />
          <rect x="12.08" y="17.08" width=".84" height=".84" />
          <rect x="9.08" y="18.08" width=".84" height=".84" />
        </svg>
      </span>
    </span>
  </button>
</template>

<style scoped>
.xz-theme-switch {
  position: relative;
  width: 60px;
  height: 33px;
  flex: 0 0 60px;
  padding: 0;
  border-radius: 12px;
  background: linear-gradient(145deg, #d8e1e3, #eef3f3);
  border: 1px solid #9aaeb340;
  box-shadow: inset 1px 2px 5px #516a7330, inset -1px -1px 2px #ffffff80;
  isolation: isolate;
  cursor: pointer;
  touch-action: manipulation;
}

.xz-theme-switch::before {
  content: '';
  position: absolute;
  inset: 0;
  border-radius: inherit;
  background: linear-gradient(150deg, #0b161f, #17252e);
  box-shadow: inset 1px 2px 5px #0009, inset -1px -1px 1px #b5ddf01a;
  opacity: 0;
  transition: opacity 0.32s ease;
  pointer-events: none;
}

.xz-knob {
  position: absolute;
  top: 3px;
  left: 3px;
  width: 25px;
  height: 25px;
  border-radius: 8px;
  background: linear-gradient(155deg, #fff6db, #e7edef 55%, #dce3e4);
  box-shadow: inset 0 1px 1px #fff, inset 0 -1px 2px #8da1a33d, 0 2px 4px #1c354b40;
  display: block;
  transform: translate3d(27px, 0, 0);
  transition: transform 0.48s cubic-bezier(.19, .84, .25, 1.025);
  isolation: isolate;
  pointer-events: none;
}

.xz-knob-night,
.xz-rim,
.xz-celestial {
  position: absolute;
  inset: 0;
  border-radius: inherit;
  pointer-events: none;
}

.xz-knob-night {
  background: linear-gradient(155deg, #3e4b58, #2d3849 55%, #6276b8);
  box-shadow: inset 0 1px 1px #b9cfee60, 0 2px 4px #0007;
  opacity: 0;
  transition: opacity 0.32s ease;
}

.xz-rim {
  transition: opacity 0.32s ease;
}

.xz-rim-sun {
  background: radial-gradient(ellipse at 50% -5%, #ffd66baf, transparent 70%);
  box-shadow: inset 0 2px 2px #fff0a5, inset 0 4px 6px #ffcc5366, 0 -2px 6px #ffbf4655;
  opacity: 1;
}

.xz-rim-moon {
  background: radial-gradient(ellipse at 50% 110%, #a9c6ffbc, transparent 68%);
  box-shadow: inset 0 -2px 2px #e1efff, inset 0 -4px 5px #89aaff77, 0 2px 6px #83a5ff60;
  opacity: 0;
}

.xz-celestial {
  display: grid;
  place-items: center;
  transition: transform 0.43s cubic-bezier(.2, .78, .22, 1), opacity 0.24s ease;
}

.xz-celestial svg {
  width: 17px;
  height: 17px;
}

.xz-sun {
  color: #80714d;
  opacity: 1;
  transform: rotate(0) scale(1);
}

.xz-moon {
  color: #f2f7ff;
  opacity: 0;
  transform: rotate(75deg) scale(0.74);
}

.xz-theme-switch[aria-checked='true'] {
  border-color: #b7d2e025;
}

.xz-theme-switch[aria-checked='true']::before,
.xz-theme-switch[aria-checked='true'] .xz-knob-night,
.xz-theme-switch[aria-checked='true'] .xz-rim-moon {
  opacity: 1;
}

.xz-theme-switch[aria-checked='true'] .xz-knob {
  transform: translate3d(0, 0, 0);
}

.xz-theme-switch[aria-checked='true'] .xz-rim-sun {
  opacity: 0;
}

.xz-theme-switch[aria-checked='true'] .xz-sun {
  opacity: 0;
  transform: rotate(-75deg) scale(0.74);
}

.xz-theme-switch[aria-checked='true'] .xz-moon {
  opacity: 1;
  transform: rotate(0) scale(1);
}

.xz-theme-switch:active .xz-knob {
  transform: translate3d(26px, 0, 0) scale(1.09, 0.96);
}

.xz-theme-switch[aria-checked='true']:active .xz-knob {
  transform: translate3d(1px, 0, 0) scale(1.09, 0.96);
}

@media (prefers-reduced-motion: reduce) {
  .xz-knob,
  .xz-celestial,
  .xz-rim,
  .xz-knob-night,
  .xz-theme-switch::before {
    transition: none !important;
  }
  .xz-sun,
  .xz-moon {
    transform: none !important;
  }
}
</style>
