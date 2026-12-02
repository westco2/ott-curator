import { Component, type ReactNode } from 'react'

/** 화면 일부에서 오류가 나도 상단 바와 검색은 남기고, 무엇이 잘못됐는지 보여준다 */
export class ErrorBoundary extends Component<{ children: ReactNode }, { error: Error | null }> {
  state = { error: null as Error | null }

  static getDerivedStateFromError(error: Error) {
    return { error }
  }

  render() {
    if (this.state.error) {
      return (
        <div className="notice">
          <p>화면을 그리다 오류가 났습니다. 새로고침해 보세요.</p>
          <p className="muted small">{this.state.error.message}</p>
        </div>
      )
    }
    return this.props.children
  }
}
