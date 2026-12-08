<script setup lang="ts">
// XiaoZhai UI / Liquid Precision V4-15 & Word Wheel inspired Glass Select (Body-Teleported)
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId } from 'vue'

export interface SelectOption {
  value: string
  label: string
  disabled?: boolean
}

const props = defineProps<{
  modelValue: string
  options: readonly SelectOption[]
  placeholder?: string
  ariaLabel?: string
  compact?: boolean
  disabled?: boolean
}>()

const emit = defineEmits<{
  'update:modelValue': [value: string]
  change: [value: string]
}>()

const root = ref<HTMLElement | null>(null)
const triggerEl = ref<HTMLElement | null>(null)
const menuEl = ref<HTMLElement | null>(null)
const open = ref(false)
const activeIndex = ref(0)
const menuStyle = ref<Record<string, string>>({})
const listboxId = useId()
let typeaheadBuffer = ''
let typeaheadTimer: number | undefined

const selectedIndex = computed(() =>
  props.options.findIndex((opt) => opt.value === props.modelValue)
)

const currentLabel = computed(() => {
  const found = props.options[selectedIndex.value]
  return found ? found.label : (props.placeholder ?? '请选择')
})

function positionMenu() {
  const trigger = triggerEl.value
  if (!trigger) return
  const rect = trigger.getBoundingClientRect()
  const estHeight = Math.min(248, props.options.length * 36 + 14)
  const spaceBelow = window.innerHeight - rect.bottom - 10
  const openUp = spaceBelow < estHeight && rect.top > estHeight
  menuStyle.value = {
    position: 'fixed',
    left: `${Math.max(8, Math.min(rect.left, window.innerWidth - Math.max(rect.width, 160) - 8))}px`,
    minWidth: `${rect.width}px`,
    top: openUp ? `${Math.max(8, rect.top - estHeight - 5)}px` : `${rect.bottom + 5}px`,
    zIndex: '9999'
  }
}

async function toggle() {
  if (props.disabled) return
  open.value = !open.value
  if (open.value) {
    const firstEnabled = props.options.findIndex((option) => !option.disabled)
    activeIndex.value = selectedIndex.value >= 0 && !props.options[selectedIndex.value]?.disabled
      ? selectedIndex.value
      : Math.max(firstEnabled, 0)
    await nextTick()
    positionMenu()
    focusActiveOption()
  }
}

function close(returnFocus = true) {
  open.value = false
  if (returnFocus) void nextTick(() => triggerEl.value?.focus())
}

function choose(opt: SelectOption) {
  if (opt.disabled) return
  emit('update:modelValue', opt.value)
  emit('change', opt.value)
  close()
}

function stepIndex(delta: number) {
  const enabled = props.options.map((option, index) => option.disabled ? -1 : index).filter((index) => index >= 0)
  if (!enabled.length) return
  const current = enabled.indexOf(activeIndex.value)
  const start = current < 0 ? (delta > 0 ? -1 : 0) : current
  activeIndex.value = enabled[(start + delta + enabled.length) % enabled.length]
}

function focusActiveOption() {
  void nextTick(() => menuEl.value?.querySelector<HTMLElement>(`#${CSS.escape(`${listboxId}-option-${activeIndex.value}`)}`)?.focus())
}

function openAt(index = selectedIndex.value) {
  if (props.disabled) return
  open.value = true
  const firstEnabled = props.options.findIndex((option) => !option.disabled)
  activeIndex.value = index >= 0 && !props.options[index]?.disabled ? index : Math.max(firstEnabled, 0)
  void nextTick(() => {
    positionMenu()
    focusActiveOption()
  })
}

function moveToBoundary(last: boolean) {
  const enabled = props.options.map((option, index) => option.disabled ? -1 : index).filter((index) => index >= 0)
  if (enabled.length) activeIndex.value = last ? enabled[enabled.length - 1] : enabled[0]
  focusActiveOption()
}

function onListboxKeydown(e: KeyboardEvent) {
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    e.preventDefault()
    stepIndex(e.key === 'ArrowDown' ? 1 : -1)
    focusActiveOption()
  } else if (e.key === 'Home' || e.key === 'End') {
    e.preventDefault()
    moveToBoundary(e.key === 'End')
  } else if (e.key === 'Escape') {
    e.preventDefault()
    close()
  } else if (e.key === 'Tab') {
    close(false)
  } else if (e.key === 'Enter' || e.key === ' ') {
    e.preventDefault()
    const option = props.options[activeIndex.value]
    if (option) choose(option)
  } else if (e.key.length === 1 && !e.ctrlKey && !e.metaKey && !e.altKey) {
    typeaheadBuffer += e.key.toLocaleLowerCase()
    window.clearTimeout(typeaheadTimer)
    typeaheadTimer = window.setTimeout(() => { typeaheadBuffer = '' }, 700)
    const match = props.options.findIndex((option) => !option.disabled && option.label.toLocaleLowerCase().startsWith(typeaheadBuffer))
    if (match >= 0) {
      activeIndex.value = match
      focusActiveOption()
    }
  }
}

function onTriggerKeydown(e: KeyboardEvent) {
  if (props.disabled) return
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    e.preventDefault()
    if (!open.value) {
      openAt(selectedIndex.value)
    } else {
      stepIndex(e.key === 'ArrowDown' ? 1 : -1)
      focusActiveOption()
    }
  } else if (e.key === 'Enter' || e.key === ' ') {
    e.preventDefault()
    if (open.value) {
      const opt = props.options[activeIndex.value]
      if (opt) choose(opt)
    } else {
      void toggle()
    }
  } else if (e.key === 'Escape' && open.value) {
    e.preventDefault()
    close()
  }
}

function onWheel(e: WheelEvent) {
  if (!open.value || !props.options.length) return
  e.preventDefault()
  stepIndex(e.deltaY > 0 ? 1 : -1)
}

function onDocPointerDown(e: PointerEvent) {
  if (!open.value) return
  const target = e.target as Node
  if (root.value?.contains(target) || menuEl.value?.contains(target)) return
  close(false)
}

function onViewportChange() {
  if (open.value) positionMenu()
}

onMounted(() => {
  document.addEventListener('pointerdown', onDocPointerDown)
  window.addEventListener('resize', onViewportChange, { passive: true })
  window.addEventListener('scroll', onViewportChange, true)
})

onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocPointerDown)
  window.removeEventListener('resize', onViewportChange)
  window.removeEventListener('scroll', onViewportChange, true)
})
</script>

<template>
  <div ref="root" class="glass-select" :class="{ open, compact, disabled }">
    <button
      ref="triggerEl"
      type="button"
      class="select-trigger"
      role="combobox"
      :aria-expanded="open"
      aria-haspopup="listbox"
      :aria-label="ariaLabel || currentLabel"
      :aria-controls="listboxId"
      :aria-activedescendant="open ? `${listboxId}-option-${activeIndex}` : undefined"
      :disabled="disabled"
      @click="toggle"
      @keydown="onTriggerKeydown"
    >
      <span class="select-text">{{ currentLabel }}</span>
      <svg class="select-chevron" viewBox="0 0 16 16" fill="none" aria-hidden="true">
        <path d="m4 6 4 4 4-4" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
      </svg>
    </button>

    <Teleport to="body">
      <Transition name="wheel-pop">
        <div
          v-if="open"
          ref="menuEl"
          class="glass-select-menu"
          :id="listboxId"
          role="listbox"
          :aria-label="ariaLabel || '选项列表'"
          :style="menuStyle"
          @wheel="onWheel"
          @keydown="onListboxKeydown"
        >
          <button
            v-for="(opt, idx) in options"
            :key="opt.value"
            type="button"
            role="option"
            class="select-option"
            :id="`${listboxId}-option-${idx}`"
            :class="{ selected: opt.value === modelValue, focused: idx === activeIndex }"
            :aria-selected="opt.value === modelValue"
            :aria-disabled="opt.disabled || undefined"
            :tabindex="idx === activeIndex && !opt.disabled ? 0 : -1"
            @focus="activeIndex = idx"
            @pointerenter="activeIndex = idx"
            @click="choose(opt)"
          >
            <span class="option-label">{{ opt.label }}</span>
            <span v-if="opt.value === modelValue" class="option-tick" aria-hidden="true">✓</span>
          </button>
        </div>
      </Transition>
    </Teleport>
  </div>
</template>

<style scoped>
.glass-select {
  position: relative;
  display: inline-block;
  min-width: 132px;
  width: 100%;
}

.glass-select.compact {
  width: auto;
  min-width: 128px;
}

.select-trigger {
  width: 100%;
  min-height: 36px;
  padding: 6px 11px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--inset);
  color: var(--ink);
  font-size: 13px;
  text-align: left;
  cursor: pointer;
  box-shadow: inset 0 1px 3px rgba(11, 41, 61, 0.08);
  transition: border-color 150ms ease, box-shadow 150ms ease, background-color 150ms ease;
}

.glass-select.compact .select-trigger {
  min-height: 31px;
  padding: 4px 10px;
  font-size: 12px;
}

.glass-select.open .select-trigger,
.select-trigger:focus-visible {
  border-color: var(--accent);
  box-shadow: 0 0 0 3px var(--accent-soft);
  outline: none;
}

.select-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.select-chevron {
  width: 15px;
  height: 15px;
  flex: none;
  color: var(--muted);
  transition: transform 200ms cubic-bezier(.16, 1, .3, 1);
}

.glass-select.open .select-chevron {
  transform: rotate(180deg);
  color: var(--accent-ink);
}

@media (prefers-reduced-motion: reduce) {
  .select-chevron {
    transition: none;
  }
}
</style>

<style>
.glass-select-menu {
  max-height: 248px;
  overflow-y: auto;
  padding: 5px;
  border: 1px solid var(--border);
  border-radius: 13px;
  background: var(--solid);
  box-shadow: 0 18px 46px rgba(8, 22, 34, 0.28), inset 0 1px 0 rgba(255, 255, 255, 0.16);
  backdrop-filter: blur(22px) saturate(140%);
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.glass-select-menu .select-option {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 7px 10px;
  border: 1px solid transparent;
  border-radius: 9px;
  background: transparent;
  color: var(--secondary);
  font-size: 12.5px;
  text-align: left;
  cursor: pointer;
  transition: background-color 120ms ease, color 120ms ease;
}

.glass-select-menu .select-option.focused,
.glass-select-menu .select-option:hover {
  background: var(--accent-soft);
  color: var(--ink);
}

.glass-select-menu .select-option.selected {
  border-color: var(--accent-line);
  background: var(--lens);
  color: var(--ink);
  font-weight: 600;
  box-shadow: var(--lens-shadow);
}

.glass-select-menu .option-tick {
  color: var(--accent-ink);
  font-size: 12px;
  font-weight: 700;
}

.wheel-pop-enter-active {
  transition: opacity 160ms cubic-bezier(.16, 1, .3, 1), transform 200ms cubic-bezier(.16, 1, .3, 1);
  transform-origin: top center;
}

.wheel-pop-leave-active {
  transition: opacity 110ms ease, transform 130ms ease;
  transform-origin: top center;
}

.wheel-pop-enter-from,
.wheel-pop-leave-to {
  opacity: 0;
  transform: translateY(-4px) scale(0.97);
}
</style>
