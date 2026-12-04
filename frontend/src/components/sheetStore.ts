import { useSyncExternalStore } from 'react'
import type { TitleCard } from '../api/client'

/** 휴대폰에서 카드를 길게 누르면 아래에서 올라오는 표시 시트 (한 번에 하나) */
let current: TitleCard | null = null
const listeners = new Set<() => void>()
const emit = () => listeners.forEach((l) => l())

export function openMarkSheet(card: TitleCard) {
  current = card
  emit()
}

export function closeMarkSheet() {
  current = null
  emit()
}

export function useMarkSheet(): TitleCard | null {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l)
      return () => listeners.delete(l)
    },
    () => current,
  )
}
