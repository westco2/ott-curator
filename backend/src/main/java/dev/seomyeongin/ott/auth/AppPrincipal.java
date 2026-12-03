package dev.seomyeongin.ott.auth;

import java.util.Collection;
import java.util.List;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/** 로그인한 가족 구성원 */
public record AppPrincipal(long id, String username, String displayName, String passwordHash) implements UserDetails {

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_USER"));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isEnabled() {
        return passwordHash != null;
    }

    /** 응답에 비밀번호 해시가 섞이지 않도록 따로 만든다 */
    public Me view() {
        return new Me(id, username, displayName);
    }

    public record Me(long id, String username, String displayName) {
    }
}
