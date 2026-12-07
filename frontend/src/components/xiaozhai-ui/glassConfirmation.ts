import { shallowRef } from 'vue'

export interface GlassConfirmation {
  title: string
  description: string
  actionLabel: string
  complete: (accepted: boolean) => void
}

export const pendingConfirmation = shallowRef<GlassConfirmation>()

export function requestGlassConfirmation(title: string, description: string, actionLabel: string) {
  if (pendingConfirmation.value) return Promise.resolve(false)
  return new Promise<boolean>(complete => {
    pendingConfirmation.value = { title, description, actionLabel, complete }
  })
}

export function finishGlassConfirmation(accepted: boolean) {
  const request = pendingConfirmation.value
  if (!request) return
  pendingConfirmation.value = undefined
  request.complete(accepted)
}
