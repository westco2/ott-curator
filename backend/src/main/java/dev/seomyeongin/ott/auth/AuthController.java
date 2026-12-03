package dev.seomyeongin.ott.auth;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 로그인 상태 · 가입 · 비밀번호 변경. 로그인 · 로그아웃 자체는 Spring Security가 처리한다
 * (POST /api/auth/login 폼, POST /api/auth/logout).
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record MeResponse(AppPrincipal.Me user, boolean signupOpen, boolean demoAvailable) {
    }

    public record SignupBody(String inviteCode, String username, String displayName, String password) {
    }

    public record PasswordBody(String current, String next) {
    }

    private final CurrentUser current;
    private final AppUserService users;
    private final DemoAccount demo;
    private final String inviteCode;
    private final SecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    public AuthController(CurrentUser current, AppUserService users, DemoAccount demo,
            @Value("${ott.auth.invite-code:}") String inviteCode) {
        this.current = current;
        this.users = users;
        this.demo = demo;
        this.inviteCode = inviteCode == null ? "" : inviteCode.strip();
    }

    /** 로그인했으면 사용자, 아니면 null. CSRF 토큰 쿠키(XSRF-TOKEN)도 여기서 내려준다 */
    @GetMapping("/me")
    public MeResponse me(CsrfToken csrf) {
        csrf.getToken();
        AppPrincipal p = current.principal();
        return new MeResponse(p == null ? null : p.view(), !inviteCode.isEmpty(), demo.enabled());
    }

    /** 가족만: 초대 코드(OTT_INVITE_CODE)가 맞아야 가입된다. 코드가 설정돼 있지 않으면 가입을 받지 않는다 */
    @PostMapping("/signup")
    public ResponseEntity<AppPrincipal.Me> signup(@RequestBody SignupBody body) {
        if (inviteCode.isEmpty()) {
            throw new AppUserService.SignupException("지금은 가입을 받지 않아요 (초대 코드 미설정)");
        }
        if (body == null || body.inviteCode() == null
                || !java.security.MessageDigest.isEqual(inviteCode.getBytes(), body.inviteCode().strip().getBytes())) {
            throw new AppUserService.SignupException("초대 코드가 맞지 않아요");
        }
        AppPrincipal p = users.signup(body.username(), body.displayName(), body.password());
        return ResponseEntity.status(HttpStatus.CREATED).body(p.view());
    }

    /**
     * 체험 계정으로 로그인 (OTT_DEMO_ENABLED=true일 때만). 비밀번호 없이 세션만 만든다 (로그인 상태 유지 쿠키는 안 준다).
     * 세션 고정 공격을 막으려고 세션 id를 새로 바꾼다.
     */
    @PostMapping("/demo")
    public ResponseEntity<AppPrincipal.Me> demoLogin(HttpServletRequest request, HttpServletResponse response) {
        if (!demo.enabled()) {
            return ResponseEntity.notFound().build();
        }
        AppPrincipal p = demo.principal();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(p, null, p.getAuthorities()));
        SecurityContextHolder.setContext(context);
        request.getSession(true);
        request.changeSessionId();
        contexts.saveContext(context, request, response);
        return ResponseEntity.ok(p.view());
    }

    @PutMapping("/password")
    public ResponseEntity<Void> password(@RequestBody PasswordBody body) {
        if (DemoAccount.isDemo(current.principal())) {
            throw new AppUserService.SignupException("체험 계정은 비밀번호를 바꿀 수 없어요");
        }
        if (body == null || !users.changePassword(current.require(), body.current(), body.next())) {
            throw new AppUserService.SignupException("현재 비밀번호가 맞지 않아요");
        }
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(AppUserService.SignupException.class)
    ResponseEntity<Map<String, String>> invalid(AppUserService.SignupException e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
    }
}
