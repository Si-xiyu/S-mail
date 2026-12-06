import { onBeforeUnmount, ref } from 'vue'

const SEND_DELAY_MS = 5000

export function useSendUndo() {
  const pending = ref(false)
  let disposed = false
  let finish: ((send: boolean) => void) | undefined

  const cancel = () => finish?.(false)

  const waitForSend = () => {
    if (pending.value || disposed) return Promise.resolve(false)
    pending.value = true
    return new Promise<boolean>(resolve => {
      const timer = window.setTimeout(() => finish?.(true), SEND_DELAY_MS)
      finish = send => {
        window.clearTimeout(timer)
        finish = undefined
        pending.value = false
        resolve(send)
      }
    })
  }

  onBeforeUnmount(() => {
    disposed = true
    cancel()
  })
  return { pending, cancel, waitForSend }
}
