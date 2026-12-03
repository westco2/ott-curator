package dev.seomyeongin.ott.auth;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** 지금 요청의 사용자. 로그인하지 않았으면 {@link #ANONYMOUS}(어떤 표시와도 맞지 않는 id) */
@Component
public class CurrentUser {

    public static final long ANONYMOUS = 0;

    public AppPrincipal principal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AppPrincipal p ? p : null;
    }

    /** 읽기 전용 조회용: 로그인 안 했으면 0 */
    public long idOrAnonymous() {
        AppPrincipal p = principal();
        return p == null ? ANONYMOUS : p.id();
    }

    /** 표시 · 추천 등 로그인이 필요한 곳 (보안 설정에서 이미 막지만 한 번 더) */
    public long require() {
        AppPrincipal p = principal();
        if (p == null) {
            throw new org.springframework.security.authentication.AuthenticationCredentialsNotFoundException("로그인이 필요합니다");
        }
        return p.id();
    }
}
