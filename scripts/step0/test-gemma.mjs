// Step 0-2: 로컬 Gemma 4(Ollama)로 리뷰 감성 분류 정확도·속도·confidence를 측정한다.
// 실행: node scripts/step0/test-gemma.mjs [모델명=gemma4:26b] [리뷰파일=reviews-sample.json]
// 주의: reviews-sample.json은 테스트용으로 직접 작성한 예시 리뷰다(실제 리뷰 아님).
//       실제 실험에서는 TMDB/국내 소스 리뷰 100개에 직접 라벨을 붙여 교체한다.

import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import path from "node:path";

const here = path.dirname(fileURLToPath(import.meta.url));
const MODEL = process.argv[2] ?? "gemma4:26b";
const FILE = process.argv[3] ?? path.join(here, "reviews-sample.json");
const OLLAMA = process.env.OLLAMA_URL ?? "http://localhost:11434";
const CONF_THRESHOLD = 0.7;

const reviews = JSON.parse(await readFile(FILE, "utf8"));

const schema = {
  type: "object",
  properties: {
    sentiment: { type: "string", enum: ["positive", "negative", "mixed"] },
    score: { type: "number" },
    confidence: { type: "number" },
    ambiguity_reason: { type: ["string", "null"], enum: ["sarcasm", "mixed", "too_short", "context", null] },
    aspects: {
      type: "object",
      properties: Object.fromEntries(["연기", "스토리", "연출", "영상미", "음악", "결말"].map((k) => [k, { type: ["integer", "null"] }])),
    },
    highlights: { type: "array", items: { type: "string" } },
    spoiler: { type: "boolean" },
  },
  required: ["sentiment", "score", "confidence", "ambiguity_reason", "aspects", "highlights", "spoiler"],
};

const SYSTEM = `너는 한국어 영화·드라마 리뷰 감성 분석기다. 리뷰 하나를 읽고 JSON으로만 답한다.
- sentiment: positive | negative | mixed (장점과 단점이 비슷한 비중으로 함께 있으면 mixed)
- score: -1.0(매우 부정) ~ 1.0(매우 긍정)
- confidence: 판단 확신도 0~1. 반어법, 너무 짧음, 맥락 부족이면 낮게 준다.
- ambiguity_reason: 모호하면 sarcasm | mixed | too_short | context, 아니면 null
- aspects: 연기/스토리/연출/영상미/음악/결말 각각 1(호평), -1(혹평), 0(중립), 언급 없으면 null
- highlights: 리뷰의 핵심 의견을 원문을 그대로 베끼지 말고 짧게 바꿔서 최대 2개
- spoiler: 줄거리 핵심이나 결말을 누설하면 true
반어법 주의: "시간 순삭… 내 인생에서", "수면제 대신 추천" 같은 표현은 칭찬 형식이지만 부정이다.`;

async function classify(text) {
  const t0 = performance.now();
  const res = await fetch(`${OLLAMA}/api/chat`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      model: MODEL,
      stream: false,
      format: schema,
      think: false,
      options: { temperature: 0 },
      messages: [
        { role: "system", content: SYSTEM },
        { role: "user", content: `리뷰: ${text}` },
      ],
    }),
  });
  if (!res.ok) throw new Error(`${res.status} ${await res.text()}`);
  const data = await res.json();
  return { out: JSON.parse(data.message.content), ms: performance.now() - t0 };
}

// 워밍업 (모델 로딩 시간 제외)
process.stdout.write(`모델 로딩 중: ${MODEL} ... `);
await classify("재밌다");
console.log("완료\n");

const rows = [];
for (const r of reviews) {
  const { out, ms } = await classify(r.text);
  const ok = out.sentiment === r.label;
  const escalate = out.confidence < CONF_THRESHOLD || out.sentiment === "mixed" || out.ambiguity_reason === "sarcasm";
  rows.push({ id: r.id, type: r.type, label: r.label, pred: out.sentiment, ok: ok ? "✅" : "❌", conf: out.confidence.toFixed(2), why: out.ambiguity_reason ?? "", escalate: escalate ? "→Claude" : "", ms: Math.round(ms) });
}
console.table(rows);

const acc = (xs) => (xs.length ? ((xs.filter((x) => x.ok === "✅").length / xs.length) * 100).toFixed(1) + "%" : "-");
const byType = Object.groupBy(rows, (r) => r.type);
console.log(`\n모델: ${MODEL}`);
console.log(`전체 정확도: ${acc(rows)} (${rows.length}개)`);
for (const [t, xs] of Object.entries(byType)) console.log(`  ${t.padEnd(8)} ${acc(xs)} (${xs.length}개)`);
const esc = rows.filter((r) => r.escalate);
const wrongNotEsc = rows.filter((r) => r.ok === "❌" && !r.escalate);
console.log(`Claude로 넘길 비율: ${((esc.length / rows.length) * 100).toFixed(1)}% (${esc.length}개)`);
console.log(`틀렸는데 넘기지 않은 리뷰(라우팅이 못 잡는 오류): ${wrongNotEsc.length}개 ${wrongNotEsc.map((r) => "#" + r.id).join(" ")}`);
console.log(`정답 처리 가정 시 라우팅 후 정확도 상한: ${(((rows.length - wrongNotEsc.length) / rows.length) * 100).toFixed(1)}%`);
const avgMs = rows.reduce((s, r) => s + r.ms, 0) / rows.length;
console.log(`평균 처리 시간: ${Math.round(avgMs)}ms/리뷰 (≈ ${(1000 / avgMs).toFixed(2)} 리뷰/초, 순차 처리 기준)`);
