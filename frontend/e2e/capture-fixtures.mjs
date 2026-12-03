// e2e 테스트용 가짜 API 응답을 지금 돌고 있는 백엔드(공개 API만)에서 받아 e2e/fixtures/api.json에 저장한다.
//   node e2e/capture-fixtures.mjs   (백엔드 8097이 켜져 있어야 함)
// 테스트는 이 파일만으로 돌아서 CI에서는 백엔드 · DB 없이 화면만 확인한다.
import { writeFileSync } from 'node:fs'

const BASE = process.env.API ?? 'http://localhost:8097'
const out = {}
/** 쿼리 순서가 달라도 같은 응답을 찾도록 키는 쿼리를 정렬해서 저장 (테스트 쪽 normalize와 같아야 함) */
export const normalize = (pathAndQuery) => {
  const url = new URL(pathAndQuery, 'http://x')
  url.searchParams.sort()
  return url.pathname + (url.search || '')
}
const get = async (path) => {
  const res = await fetch(BASE + path)
  if (!res.ok) throw new Error(`${res.status} ${path}`)
  out[normalize(path)] = await res.json()
  return out[normalize(path)]
}

await get('/api/providers')
await get('/api/genres')
await get('/api/featured')
// 홈 줄은 6개씩 이어 받는다. 줄마다 작품은 12편까지만 (파일 크기)
for (let offset = 0; ; offset += 6) {
  const page = await get(`/api/home?offset=${offset}&limit=6`)
  for (const row of page.rows) {
    row.items = row.items.slice(0, 12)
    if (row.ranks) row.ranks = row.ranks.slice(0, 12)
    if (row.reasons) row.reasons = row.reasons.slice(0, 12)
  }
  if (!page.hasMore || offset > 30) break
}
for (const q of ['page=0', 'page=1', 'genre=DRAMA&page=0', 'genre=COMEDY&page=0', 'provider=8&page=0']) {
  await get(`/api/titles?${q}&size=40&sort=POPULAR`)
}
const first = out[normalize('/api/home?offset=0&limit=6')].rows[0].items[0].id
await get(`/api/titles/${first}`)
await get(`/api/titles/${first}/seasons`)
await get(`/api/titles/${first}/similar`)
writeFileSync(new URL('./fixtures/api.json', import.meta.url), JSON.stringify(out))
console.log(Object.keys(out).length, '개 응답 저장, 상세 예시 작품', first)
