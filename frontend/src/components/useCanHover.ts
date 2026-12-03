import { useSyncExternalStore } from 'react'

const query = typeof window !== 'undefined' ? window.matchMedia('(hover: hover) and (pointer: fine)') : null

/** 마우스처럼 올려 볼 수 있는 기기인지 (휴대폰 · 태블릿 터치는 false). 카드 위 표시 버튼은 이때만 그린다 */
export function useCanHover() {
  return useSyncExternalStore(
    (onChange) => {
      query?.addEventListener('change', onChange)
      return () => query?.removeEventListener('change', onChange)
    },
    () => query?.matches ?? false,
  )
}
