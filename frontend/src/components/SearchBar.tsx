import { useQuery } from '@tanstack/react-query'
import { useEffect, useId, useRef, useState } from 'react'
import { useLocation, useNavigate, useSearchParams } from 'react-router'
import { Search, X } from 'lucide-react'
import { api, TMDB_IMAGE } from '../api/client'

/**
 * 상단 검색: 평소에는 돋보기 버튼만 보이고, 누르거나 "/" 키를 누르면 검색창이 열린다.
 * 제목 · 원제 · 영어 제목 · 초성("ㅇㅈㅇㄱㅇ"), 입력하면 자동완성 8개, Enter는 검색 결과 페이지. Esc나 바깥을 누르면 닫힌다.
 */
export function SearchBar() {
  const [params] = useSearchParams()
  const [text, setText] = useState(params.get('q') ?? '')
  const [debounced, setDebounced] = useState(text)
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(-1)
  const navigate = useNavigate()
  const listId = useId()
  const boxRef = useRef<HTMLDivElement>(null)
  const inputRef = useRef<HTMLInputElement>(null)
  const onSearchPage = useLocation().pathname === '/search'
  const [expanded, setExpanded] = useState(onSearchPage)
  const isOpen = expanded || onSearchPage

  const expand = () => {
    setExpanded(true)
    requestAnimationFrame(() => inputRef.current?.focus())
  }
  const collapse = () => {
    setOpen(false)
    if (!onSearchPage) setExpanded(false)
  }

  // "/" 키로 검색 열기 (입력 중일 때는 제외)
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const el = e.target as HTMLElement
      if (e.key !== '/' || e.metaKey || e.ctrlKey || el.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(el.tagName)) return
      e.preventDefault()
      expand()
    }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [])

  useEffect(() => {
    const t = setTimeout(() => setDebounced(text.trim()), 200)
    return () => clearTimeout(t)
  }, [text])

  useEffect(() => {
    const close = (e: MouseEvent) => {
      if (boxRef.current?.contains(e.target as Node)) return
      setOpen(false)
      if (!inputRef.current?.value) setExpanded(false)
    }
    document.addEventListener('mousedown', close)
    return () => document.removeEventListener('mousedown', close)
  }, [])

  const suggest = useQuery({
    queryKey: ['suggest', debounced],
    queryFn: () => api.search(debounced, 8),
    enabled: debounced.length > 0,
    staleTime: 60_000,
  })
  const items = debounced.length > 0 ? (suggest.data ?? []) : []

  const go = (path: string) => {
    setOpen(false)
    setActive(-1)
    if (!path.startsWith('/search')) {
      setExpanded(false)
      setText('')
    }
    navigate(path)
  }

  const onKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault()
      setOpen(true)
      setActive((i) => Math.min(i + 1, items.length - 1))
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      setActive((i) => Math.max(i - 1, -1))
    } else if (e.key === 'Escape') {
      collapse()
      inputRef.current?.blur()
    } else if (e.key === 'Enter') {
      e.preventDefault()
      if (active >= 0 && items[active]) go(`/title/${items[active].id}`)
      else if (text.trim()) go(`/search?q=${encodeURIComponent(text.trim())}`)
    }
  }

  if (!isOpen) {
    return (
      <button className="search-toggle" onClick={expand} aria-label="검색 열기 ( / )" title="검색 ( / )">
        <Search size={20} aria-hidden />
      </button>
    )
  }

  return (
    <div className="search open" ref={boxRef}>
      <Search className="search-icon" size={18} aria-hidden />
      <input
        ref={inputRef}
        type="search"
        placeholder="제목, 원제, 초성으로 검색 (예: ㅇㅈㅇㄱㅇ)"
        value={text}
        onChange={(e) => {
          setText(e.target.value)
          setOpen(true)
          setActive(-1)
        }}
        onFocus={() => setOpen(true)}
        onKeyDown={onKeyDown}
        role="combobox"
        aria-expanded={open && items.length > 0}
        aria-controls={listId}
        aria-activedescendant={active >= 0 ? `${listId}-${active}` : undefined}
        aria-label="작품 검색"
      />
      {!onSearchPage && (
        <button className="search-close" onClick={() => { setText(''); collapse() }} aria-label="검색 닫기">
          <X size={18} aria-hidden />
        </button>
      )}
      {open && items.length > 0 && (
        <ul className="suggest" id={listId} role="listbox">
          {items.map((t, i) => (
            <li
              key={t.id}
              id={`${listId}-${i}`}
              role="option"
              aria-selected={i === active}
              className={i === active ? 'active' : undefined}
              onMouseDown={(e) => {
                e.preventDefault()
                go(`/title/${t.id}`)
              }}
              onMouseEnter={() => setActive(i)}
            >
              {t.posterPath ? <img src={`${TMDB_IMAGE}/w92${t.posterPath}`} alt="" /> : <span className="thumb" />}
              <span className="suggest-text">
                <strong>{t.titleKo ?? t.originalTitle}</strong>
                <span className="muted">
                  {[t.releaseDate?.slice(0, 4), t.type === 'MOVIE' ? '영화' : '드라마', t.originalTitle !== t.titleKo ? t.originalTitle : null]
                    .filter(Boolean)
                    .join(' · ')}
                </span>
              </span>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}
