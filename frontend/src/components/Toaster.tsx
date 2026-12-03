import { dismissToast, useToast } from './toast'

/** 화면 아래 가운데 알림 (휴대폰은 아래 탭 위). 읽어 주는 프로그램에도 조용히 알린다 */
export function Toaster() {
  const toast = useToast()
  return (
    <div className="toaster" role="status" aria-live="polite">
      {toast && (
        <div key={toast.id} className={`toast${toast.error ? ' error' : ''}`}>
          <span className="toast-message">{toast.message}</span>
          {toast.action && (
            <button
              className="toast-action"
              onClick={() => {
                toast.action!.run()
                dismissToast()
              }}
            >
              {toast.action.label}
            </button>
          )}
        </div>
      )}
    </div>
  )
}
