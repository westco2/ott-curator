/**
 * 사이트 로고 "오늘 뭐 볼까?": 빨간 말풍선 속 재생 버튼 + 블랙한산스 글자, 물음표만 빨갛게 살짝 기울임.
 * 글꼴은 로고 글자(오늘 뭐 볼까?)만 잘라 낸 블랙한산스(OFL, 2.6KB)를 public/fonts에 두고 쓴다.
 */
export function LogoMark({ size = 28 }: { size?: number }) {
  return (
    <svg className="logo-mark" width={size} height={size} viewBox="0 0 32 32" aria-hidden>
      <path d="M6 3h20a4 4 0 0 1 4 4v13a4 4 0 0 1-4 4H14l-6.5 5.2c-.7.5-1.5 0-1.5-.8V24a4 4 0 0 1-4-4V7a4 4 0 0 1 4-4z" fill="var(--accent)" />
      <path d="M13 9.2v9.6c0 .7.8 1.1 1.4.7l7-4.8c.5-.3.5-1.1 0-1.4l-7-4.8c-.6-.4-1.4 0-1.4.7z" fill="#fff" />
    </svg>
  )
}

export function Logo() {
  return (
    <>
      <LogoMark />
      <span className="logo-text">오늘 뭐 볼까<span className="logo-q">?</span></span>
    </>
  )
}
