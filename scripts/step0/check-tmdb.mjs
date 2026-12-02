// Step 0-1: TMDB에서 한국(KR) OTT 목록과 OTT별 작품 수, 리뷰 수, IMDb ID 연결률을 확인한다.
// 실행: TMDB_API_KEY=... node scripts/step0/check-tmdb.mjs
//   (TMDB 설정 > API 의 "API 읽기 액세스 토큰(v4)" 또는 "API 키(v3)" 둘 다 지원)

const KEY = process.env.TMDB_API_KEY;
if (!KEY) {
  console.error("TMDB_API_KEY 환경변수가 필요합니다. https://www.themoviedb.org/settings/api");
  process.exit(1);
}
const isBearer = KEY.length > 40; // v4 토큰은 긴 JWT
const BASE = "https://api.themoviedb.org/3";

async function tmdb(path, params = {}) {
  const url = new URL(BASE + path);
  if (!isBearer) url.searchParams.set("api_key", KEY);
  for (const [k, v] of Object.entries(params)) url.searchParams.set(k, String(v));
  const res = await fetch(url, {
    headers: isBearer ? { Authorization: `Bearer ${KEY}` } : {},
  });
  if (!res.ok) throw new Error(`${res.status} ${path}: ${await res.text()}`);
  return res.json();
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// 1) KR provider 목록
const [movieProv, tvProv] = await Promise.all([
  tmdb("/watch/providers/movie", { watch_region: "KR", language: "ko-KR" }),
  tmdb("/watch/providers/tv", { watch_region: "KR", language: "ko-KR" }),
]);
const providers = new Map();
for (const p of [...movieProv.results, ...tvProv.results]) {
  providers.set(p.provider_id, { id: p.provider_id, name: p.provider_name, priority: p.display_priorities?.KR ?? 999 });
}
const list = [...providers.values()].sort((a, b) => a.priority - b.priority);
console.log(`\n## KR provider ${list.length}개 (우선순위 상위 25)`);
console.table(list.slice(0, 25));

// 관심 OTT 이름으로 찾기
const WANT = ["Netflix", "TVING", "wavve", "Coupang Play", "Disney Plus", "Watcha", "Apple TV Plus", "Amazon Prime Video", "U+모바일tv", "LaftelTV"];
const found = WANT.map((w) => ({
  want: w,
  match: list.filter((p) => p.name.toLowerCase().replace(/\s/g, "").includes(w.toLowerCase().replace(/\s/g, ""))).map((p) => `${p.name}(${p.id})`).join(", ") || "❌ 없음",
}));
console.log("\n## 관심 OTT 매칭");
console.table(found);

// 2) OTT별 작품 수 (구독형 flatrate 기준)
const targets = list.filter((p) => found.some((f) => f.match.includes(`(${p.id})`)));
const counts = [];
for (const p of targets) {
  const common = { watch_region: "KR", with_watch_providers: p.id, with_watch_monetization_types: "flatrate" };
  const [m, t] = await Promise.all([tmdb("/discover/movie", common), tmdb("/discover/tv", common)]);
  counts.push({ provider: p.name, id: p.id, movies: m.total_results, tv: t.total_results });
  await sleep(100);
}
console.log("\n## OTT별 작품 수 (flatrate)");
console.table(counts);

// 3) 샘플: 넷플릭스(또는 첫 OTT) 인기작 40개로 리뷰 수, IMDb ID 연결률 확인
const sampleProv = targets[0];
if (sampleProv) {
  const ids = [];
  for (const page of [1, 2]) {
    const r = await tmdb("/discover/movie", { watch_region: "KR", with_watch_providers: sampleProv.id, sort_by: "popularity.desc", page, language: "ko-KR" });
    ids.push(...r.results.map((x) => ({ id: x.id, title: x.title })));
  }
  let withImdb = 0;
  const reviewCounts = [];
  for (const { id } of ids) {
    const [ext, rev] = await Promise.all([tmdb(`/movie/${id}/external_ids`), tmdb(`/movie/${id}/reviews`)]);
    if (ext.imdb_id) withImdb++;
    reviewCounts.push(rev.total_results);
    await sleep(60);
  }
  reviewCounts.sort((a, b) => a - b);
  const q = (p) => reviewCounts[Math.floor((reviewCounts.length - 1) * p)];
  console.log(`\n## 샘플: ${sampleProv.name} 인기 영화 ${ids.length}편`);
  console.log(`IMDb ID 연결률: ${((withImdb / ids.length) * 100).toFixed(1)}%`);
  console.log(`TMDB 리뷰 수 분포: 최소 ${q(0)} / 중앙값 ${q(0.5)} / 90% ${q(0.9)} / 최대 ${q(1)}`);
  console.log(`리뷰 0개 작품: ${reviewCounts.filter((c) => c === 0).length}편`);
}
