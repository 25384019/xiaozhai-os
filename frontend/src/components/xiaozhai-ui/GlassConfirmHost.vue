<script setup lang="ts">
// XiaoZhai UI glowing transfer modal, adapted to the existing confirmation flows.
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import GlassButton from './GlassButton.vue'
import { finishGlassConfirmation, pendingConfirmation } from './glassConfirmation'

const route = useRoute()
const dialog = ref<HTMLDialogElement>()
let returnFocus: HTMLElement | undefined

watch(pendingConfirmation, async request => {
  if (request) {
    returnFocus = document.activeElement instanceof HTMLElement ? document.activeElement : undefined
    await nextTick()
    if (pendingConfirmation.value === request && !dialog.value?.open) dialog.value?.showModal()
  } else {
    dialog.value?.close()
    if (returnFocus?.isConnected) returnFocus.focus()
    returnFocus = undefined
  }
})
watch(() => route.fullPath, () => finishGlassConfirmation(false))
onBeforeUnmount(() => finishGlassConfirmation(false))
</script>

<template>
  <dialog ref="dialog" class="glass-confirm" aria-labelledby="glass-confirm-heading"
    aria-describedby="glass-confirm-body" @cancel.prevent="finishGlassConfirmation(false)">
    <template v-if="pendingConfirmation">
      <div class="confirm-sign" aria-hidden="true">!</div>
      <h2 id="glass-confirm-heading">{{ pendingConfirmation.title }}</h2>
      <p id="glass-confirm-body">{{ pendingConfirmation.description }}</p>
      <footer>
        <GlassButton type="button" class="confirm-cancel" autofocus @click="finishGlassConfirmation(false)">取消</GlassButton>
        <GlassButton type="button" class="confirm-action" @click="finishGlassConfirmation(true)">
          {{ pendingConfirmation.actionLabel }}
        </GlassButton>
      </footer>
    </template>
  </dialog>
</template>

<style scoped>
.glass-confirm {
  box-sizing: border-box;
  width: min(440px, calc(100% - 28px));
  padding: 23px;
  border: 1px solid #d7dcff80;
  border-radius: 20px;
  color: #f1f3ff;
  background: radial-gradient(ellipse at 0 0,#7151755c,transparent 62%), linear-gradient(145deg,#303858,#202842);
  box-shadow: inset 0 1px #ffffff5e, 0 23px 85px #080c23ac;
}
.glass-confirm[open] { animation: confirm-in 240ms cubic-bezier(.16,1,.3,1) both; }
.glass-confirm::backdrop { background: #090e22aa; backdrop-filter: blur(4px); }
.confirm-sign { display: grid; place-items: center; width: 34px; height: 34px; border-radius: 10px; background:#f1b9d4; color:#622948; font-weight:700; }
h2 { margin: 13px 0 8px; font-size: 20px; }
p { margin: 0; color: #d3ddf3; line-height: 1.65; overflow-wrap: anywhere; }
footer { display: flex; justify-content: flex-end; gap: 9px; margin-top: 20px; }
footer button { padding: 7px 12px; border: 1px solid #dce5ff55; border-radius: 9px; font: inherit; cursor: pointer; }
.confirm-cancel { background:#9caed52e; color:#f1f3ff; }
.confirm-action { background:#efb9d6; color:#4e203b; }
button:focus-visible { outline:2px solid #e3d8ff; outline-offset:2px; }
@keyframes confirm-in { from { opacity:0; transform:translateY(7px) scale(.985); } }
@media (prefers-reduced-motion: reduce) { .glass-confirm[open] { animation:none; } }
</style>
