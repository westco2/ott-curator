/** 카드 · 상세에서 함께 쓰는 평점 · 순위 계산 (컴포넌트 파일과 나눠 둬야 개발 서버의 빠른 새로고침이 된다) */

/** 투표가 이보다 적은 평점은 보여 주지 않는다 (투표 1~2개로 10.0이 나오는 경우가 많다. TMDB 작품의 37%가 10표 미만) */
export const MIN_VOTES = 10

/** 믿을 만한 평점만: 투표가 MIN_VOTES 이상이고 0이 아닐 때 (공개 전 작품은 0.0으로 온다) */
export function trustedScore(score: number | null | undefined, votes: number | null | undefined): number | null {
  return score && (votes ?? 0) >= MIN_VOTES ? score : null
}

/** 품질점수 백분위 → "상위 N%"의 N (1~100) */
export const topPercent = (pct: number) => Math.max(1, Math.round((1 - pct) * 100))
