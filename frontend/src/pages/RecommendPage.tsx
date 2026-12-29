import { useMutation, useQuery } from '@tanstack/react-query'
import { Ban, Heart, RotateCcw, SendHorizontal, Sparkles } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import { api, TMDB_IMAGE, type ChatMessage, type RecommendAnswer } from '../api/client'
import { QualityBadge } from '../components/TitleCardView'
import { useAuth } from '../components/useAuth'
import { LoginRequired } from '../components/UserMenu'

type Turn = { role: 'user'; content: string } | { role: 'assistant'; content: string; answer?: RecommendAnswer }

const STORE = 'ott-curator.chat'
const EXAMPLES = [
  '비 오는 날 혼자 보기 좋은 잔잔한 한국 영화',
  '인터스텔라 같은 영화',
  '넷플릭스에 있는 짧고 웃긴 드라마',
  '실화 바탕 스릴러, 최근 작품으로',
]

/**
 * 채팅 추천. 대화는 이 브라우저 탭(sessionStorage)에만 남고 서버는 저장하지 않는다.
 * 이미 보여준 작품은 다음 추천에서 빼서 "더 보여줘"가 새 작품을 내놓게 한다.
 */
/** 채팅 추천은 내 좋아요 · 구독 OTT를 쓰므로 로그인해야 한다. 대화는 사람마다 따로 저장 */
export function RecommendPage() {
  const { user, ready } = useAuth()
  if (!ready) return null
  if (!user) return <LoginRequired what="채팅 추천은 내 좋아요와 구독 OTT를 바탕으로 골라 드려서 로그인이 필요해요." />
  return <ChatRecommend key={user.id} storeKey={`${STORE}.${user.id}`} />
}

function ChatRecommend({ storeKey }: { storeKey: string }) {
  const [turns, setTurns] = useState<Turn[]>(() => {
    try {
      return JSON.parse(sessionStorage.getItem(storeKey) ?? '[]') as Turn[]
    } catch {
      return []
    }
  })
  const [input, setInput] = useState('')
  const end = useRef<HTMLDivElement>(null)

  useEffect(() => {
    sessionStorage.setItem(storeKey, JSON.stringify(turns))
  }, [turns, storeKey])

  const ask = useMutation({
    mutationFn: (history: Turn[]) => {
      const messages: ChatMessage[] = history.map((t) => ({ role: t.role, content: t.content }))
      const shown = history.flatMap((t) => (t.role === 'assistant' ? (t.answer?.items.map((i) => i.title.id) ?? []) : []))
      return api.recommend(messages, shown)
    },
    onSuccess: (answer) => setTurns((prev) => [...prev, { role: 'assistant', content: answer.reply, answer }]),
  })

  useEffect(() => {
    end.current?.scrollIntoView({ behavior: 'smooth', block: 'end' })
  }, [turns.length, ask.isPending])

  const submit = (text: string) => {
    const content = text.trim()
    if (!content || ask.isPending) return
    const next: Turn[] = [...turns, { role: 'user', content }]
    setTurns(next)
    setInput('')
    ask.mutate(next)
  }

  return (
    <div className="recommend-page">
      <section className="chat" aria-label="추천 대화">
        <header className="chat-head">
          <h1><Sparkles size={22} aria-hidden /> 추천받기</h1>
          {turns.length > 0 && (
            <button className="ghost" onClick={() => { setTurns([]); ask.reset() }}>
              <RotateCcw size={16} aria-hidden /> 새 대화
            </button>
          )}
        </header>
        <p className="muted small">우리 DB에 있는 작품에서, 봤어요로 표시한 것은 빼고 골라 드려요. 좋아요/관심 없음 표시가 많을수록 취향에 맞춰집니다.</p>

        <div className="chat-log" aria-live="polite">
          {turns.length === 0 && (
            <div className="chat-empty">
              <p>어떤 작품을 보고 싶은지 편하게 말해 주세요.</p>
              <div className="chips">
                {EXAMPLES.map((e) => <button key={e} className="pill" onClick={() => submit(e)}>{e}</button>)}
              </div>
            </div>
          )}
          {turns.map((t, i) =>
            t.role === 'user' ? (
              <p key={i} className="bubble user">{t.content}</p>
            ) : (
              <div key={i} className="bubble assistant">
                {t.answer?.criteria.summary && <p className="criteria muted small">찾은 조건: {t.answer.criteria.summary}</p>}
                <p>{t.content}</p>
                {t.answer && t.answer.items.length > 0 && (
                  <ol className="picks">
                    {t.answer.items.map(({ title, reason }) => (
                      <li key={title.id}>
                        <Link to={`/title/${title.id}`} className="pick">
                          {title.posterPath ? <img src={`${TMDB_IMAGE}/w185${title.posterPath}`} alt="" loading="lazy" /> : <span className="pick-noposter" />}
                          <span className="pick-body">
                            <b>{title.titleKo ?? title.originalTitle}</b>
                            <span className="muted small">
                              {[title.type === 'MOVIE' ? '영화' : '드라마', title.releaseDate?.slice(0, 4), title.genres.slice(0, 2).join(' · ')].filter(Boolean).join(' · ')}
                              <QualityBadge pct={title.qualityPct} prefix=" · " />
                            </span>
                            <span className="pick-reason">{reason}</span>
                          </span>
                        </Link>
                      </li>
                    ))}
                  </ol>
                )}
              </div>
            ),
          )}
          {ask.isPending && <p className="bubble assistant muted">작품을 고르는 중… (20~30초쯤 걸려요)</p>}
          {ask.isError && (
            <p className="bubble assistant error-text">
              {ask.error.message}{' '}
              <button className="ghost" onClick={() => ask.mutate(turns)}>다시 시도</button>
            </p>
          )}
          <div ref={end} />
        </div>

        <form className="chat-input" onSubmit={(e) => { e.preventDefault(); submit(input) }}>
          <input
            value={input}
            onChange={(e) => setInput(e.target.value)}
            placeholder={turns.length ? '예: 좀 더 밝은 걸로 / 드라마로 / 더 보여줘' : '예: 주말에 몰아볼 스릴러 드라마'}
            maxLength={500}
            aria-label="추천 요청"
          />
          {input.length >= 400 && (
            <span className={`chat-count${input.length >= 500 ? ' full' : ''}`} aria-live="polite">{input.length}/500</span>
          )}
          <button type="submit" disabled={!input.trim() || ask.isPending} aria-label="보내기">
            <SendHorizontal size={18} aria-hidden />
          </button>
        </form>
      </section>
      <MyTaste />
    </div>
  )
}

/** 추천받기 옆에 보여 줄 최근 좋아요 수 (나머지는 내 목록에서) */
const TASTE_PREVIEW = 8
/** 관심 없음은 제목만 이만큼 */
const DISLIKE_PREVIEW = 5

/** 내 취향 요약: 최근 좋아요 몇 편과 관심 없음 몇 편만. 전체는 내 목록으로 */
function MyTaste() {
  const reactions = useQuery({ queryKey: ['reactions'], queryFn: api.reactions })
  const liked = reactions.data?.filter((r) => r.reaction === 'LIKE') ?? []
  const disliked = reactions.data?.filter((r) => r.reaction === 'DISLIKE') ?? []
  return (
    <aside className="taste" aria-label="내 취향">
      <div className="taste-head">
        <h2><Heart size={18} aria-hidden /> 좋아요 <span className="muted">{liked.length}</span></h2>
        {liked.length > TASTE_PREVIEW && <Link to="/my" className="link-button small">모두 보기</Link>}
      </div>
      {liked.length === 0 ? (
        <p className="muted small">작품 상세에서 좋아요를 누르면 비슷한 작품을 더 추천해요.</p>
      ) : (
        <ul className="taste-list">
          {liked.slice(0, TASTE_PREVIEW).map(({ title }) => (
            <li key={title.id}>
              <Link to={`/title/${title.id}`} title={title.titleKo ?? title.originalTitle ?? undefined}>
                {title.posterPath
                  ? <img src={`${TMDB_IMAGE}/w154${title.posterPath}`} alt={title.titleKo ?? ''} loading="lazy" />
                  : <span className="taste-noposter">{title.titleKo ?? title.originalTitle}</span>}
              </Link>
            </li>
          ))}
        </ul>
      )}
      <h2><Ban size={18} aria-hidden /> 관심 없음 <span className="muted">{disliked.length}</span></h2>
      {disliked.length === 0 ? (
        <p className="muted small">관심 없음으로 표시한 작품은 추천하지 않아요.</p>
      ) : (
        <p className="small">
          {disliked.slice(0, DISLIKE_PREVIEW).map(({ title }, i) => (
            <span key={title.id}>{i > 0 && ', '}<Link to={`/title/${title.id}`}>{title.titleKo ?? title.originalTitle}</Link></span>
          ))}
          {disliked.length > DISLIKE_PREVIEW && <span className="muted"> 외 {disliked.length - DISLIKE_PREVIEW}편</span>}
        </p>
      )}
    </aside>
  )
}
