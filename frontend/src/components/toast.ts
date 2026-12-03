import { useSyncExternalStore } from 'react'

/** 화면 아래에 잠깐 뜨는 알림 한 줄. 새 알림이 오면 이전 것을 바로 바꾼다 (쌓지 않는다) */
export type Toast = { id: number; message: string; action?: { label: string; run: () => void }; error?: boolean }

let current: Toast | null = null
let timer: ReturnType<typeof setTimeout> | undefined
let seq = 0
const listeners = new Set<() => void>()
const emit = () => listeners.forEach((l) => l())

export function showToast(message: string, options: { action?: Toast['action']; error?: boolean } = {}) {
  current = { id: ++seq, message, ...options }
  clearTimeout(timer)
  // 되돌리기가 있으면 누를 시간을 조금 더 준다
  timer = setTimeout(dismissToast, options.action ? 4000 : 2200)
  emit()
}

export function dismissToast() {
  clearTimeout(timer)
  current = null
  emit()
}

export function useToast(): Toast | null {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l)
      return () => listeners.delete(l)
    },
    () => current,
  )
}
