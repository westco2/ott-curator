import { TMDB_IMAGE } from '../api/client'

/**
 * TMDB가 주는 로고가 잘려 있어 알아보기 어려운 OTT는 글자 배지로 대신 그린다.
 * (Watcha 로고는 'W'의 일부만 확대된 이미지라 작은 크기에서 무늬처럼 보인다)
 */
const LETTER_BADGE: Record<number, { text: string; bg: string }> = {
  97: { text: 'W', bg: '#ff0558' },
}

export function ProviderLogo({ id, name, logoPath, size = 'w45', decorative = false, className }: {
  id: number
  name: string
  logoPath: string | null
  size?: 'w45' | 'w92'
  /** 옆에 이름이 같이 보이면 true (스크린리더가 두 번 읽지 않게) */
  decorative?: boolean
  className?: string
}) {
  const badge = LETTER_BADGE[id]
  if (badge) {
    return (
      <span
        className={`logo-badge${className ? ` ${className}` : ''}`}
        style={{ background: badge.bg }}
        role={decorative ? undefined : 'img'}
        aria-label={decorative ? undefined : name}
        aria-hidden={decorative || undefined}
        title={decorative ? undefined : name}
      >
        {badge.text}
      </span>
    )
  }
  if (!logoPath) return null
  return <img className={className} src={`${TMDB_IMAGE}/${size}${logoPath}`} alt={decorative ? '' : name} title={decorative ? undefined : name} />
}
