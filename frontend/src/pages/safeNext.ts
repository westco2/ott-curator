/** 다른 사이트로 튕겨 나가지 않게 우리 사이트 안 경로만 허용 */
export const safeNext = (next: string | null) => (next && next.startsWith('/') && !next.startsWith('//') ? next : '/')
