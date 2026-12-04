const DELAY = 450
const SLOP = 10

/** 길게 눌러 실행된 직후인지 (따라오는 클릭을 한 번 막는다). 손가락은 한 번에 한 카드만 누르므로 하나로 충분 */
let fired = false
let stopCurrent: (() => void) | null = null

/**
 * 터치로 길게 누르기 (카드 수백 장에 쓰므로 훅이 아닌 일반 함수). 손가락이 SLOP 넘게 움직이거나(줄 넘기기 · 스크롤) 떼면 취소한다.
 * 길게 눌러 실행된 뒤 따라오는 클릭(링크 이동)과 폰 기본 메뉴(이미지 저장 · 링크 미리보기)는 막는다.
 * 움직임은 window에서 듣는다 — 카드 줄이 끌기를 시작하면 포인터를 줄이 가져가 카드에는 이벤트가 오지 않는다.
 */
export function longPress(onLongPress: () => void) {
  return {
    onPointerDown: (e: React.PointerEvent) => {
      fired = false
      stopCurrent?.()
      if (e.pointerType !== 'touch') return
      const x = e.clientX
      const y = e.clientY
      const move = (ev: PointerEvent) => {
        if (Math.abs(ev.clientX - x) > SLOP || Math.abs(ev.clientY - y) > SLOP) stop()
      }
      const stop = () => {
        window.clearTimeout(timer)
        window.removeEventListener('pointermove', move)
        window.removeEventListener('pointerup', stop)
        window.removeEventListener('pointercancel', stop)
        stopCurrent = null
      }
      const timer = window.setTimeout(() => {
        stop()
        fired = true
        navigator.vibrate?.(10)
        onLongPress()
      }, DELAY)
      window.addEventListener('pointermove', move)
      window.addEventListener('pointerup', stop)
      window.addEventListener('pointercancel', stop)
      stopCurrent = stop
    },
    onClickCapture: (e: React.MouseEvent) => {
      if (!fired) return
      fired = false
      e.preventDefault()
      e.stopPropagation()
    },
    onContextMenu: (e: React.MouseEvent) => e.preventDefault(),
  }
}
