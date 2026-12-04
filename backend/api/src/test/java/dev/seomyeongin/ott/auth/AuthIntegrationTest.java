package dev.seomyeongin.ott.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import dev.seomyeongin.ott.TestcontainersConfiguration;

/** 로그인 · 가입 · 권한 · CSRF를 실제 HTTP 흐름(MockMvc + 실제 보안 설정)으로 확인한다. */
@SpringBootTest(properties = { "ott.admin.password=test", "ott.auth.invite-code=family", "ott.auth.owner-password=owner-pass",
        "ott.auth.owner-username=mom" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AuthIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    org.springframework.security.crypto.password.PasswordEncoder encoder;
    @Autowired
    OwnerAccountInitializer ownerInitializer;

    long movie;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, user_reaction, persistent_logins cascade");
        jdbc.update("delete from app_user where id <> 1");
        // 테스트 클래스끼리 DB를 같이 쓰므로 주인 계정을 매번 이 테스트 값으로 맞춘다
        jdbc.update("update app_user set username = 'mom', password_hash = ? where id = 1", encoder.encode("owner-pass"));
        movie = jdbc.queryForObject("""
                insert into title (type, tmdb_id, title_ko, original_title, detail_fetched_at) values ('MOVIE', 1, '기생충', 'Parasite', now())
                returning id""", Long.class);
    }

    @Test
    void 로그인_안_하면_조회는_되고_표시_추천_내목록은_401() throws Exception {
        mvc.perform(get("/api/titles/" + movie)).andExpect(status().isOk()).andExpect(jsonPath("$.reaction").isEmpty());
        mvc.perform(get("/api/me/rows")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me/library")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/titles/" + movie + "/reaction").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"reaction\":\"LIKE\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me")).andExpect(status().isOk()).andExpect(jsonPath("$.user").isEmpty())
                .andExpect(jsonPath("$.signupOpen").value(true));
    }

    @Test
    void 주인_계정에_비밀번호가_없으면_설정값으로_정한다() throws Exception {
        jdbc.update("update app_user set username = 'owner', password_hash = null where id = 1");
        ownerInitializer.run(null);
        assertThat(jdbc.queryForObject("select username from app_user where id = 1", String.class)).isEqualTo("mom");
        login("mom", "owner-pass", false);
    }

    @Test
    void 로그인하면_세션으로_표시가_저장되고_다른_사람에겐_안_보인다() throws Exception {
        MockHttpSession session = login("mom", "owner-pass", false);
        mvc.perform(get("/api/auth/me").session(session)).andExpect(jsonPath("$.user.username").value("mom"));
        mvc.perform(put("/api/titles/" + movie + "/reaction").session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"reaction\":\"LIKE\"}")).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select user_id from user_reaction where title_id = ?", Long.class, movie)).isEqualTo(1L);
        mvc.perform(get("/api/titles/" + movie).session(session)).andExpect(jsonPath("$.reaction").value("LIKE"));
        mvc.perform(get("/api/titles/" + movie)).andExpect(jsonPath("$.reaction").isEmpty());   // 다른 사람(비로그인)에겐 안 보인다
    }

    @Test
    void CSRF_토큰이_없으면_쓰기_요청을_막는다() throws Exception {
        MockHttpSession session = login("mom", "owner-pass", false);
        mvc.perform(put("/api/titles/" + movie + "/reaction").session(session)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reaction\":\"LIKE\"}")).andExpect(status().isForbidden());
    }

    @Test
    void 비밀번호가_틀리면_401() throws Exception {
        mvc.perform(post("/api/auth/login").with(csrf()).param("username", "mom").param("password", "wrong"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.message").exists());
    }

    @Test
    void 초대_코드가_맞아야_가입되고_가입한_계정으로_로그인된다() throws Exception {
        mvc.perform(post("/api/auth/signup").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"inviteCode\":\"nope\",\"username\":\"dad\",\"displayName\":\"아빠\",\"password\":\"password1\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/signup").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"inviteCode\":\"family\",\"username\":\"Dad\",\"displayName\":\"아빠\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/signup").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"inviteCode\":\"family\",\"username\":\"Dad\",\"displayName\":\"아빠\",\"password\":\"password1\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.username").value("dad"));
        mvc.perform(post("/api/auth/signup").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"inviteCode\":\"family\",\"username\":\"dad\",\"displayName\":\"아빠2\",\"password\":\"password1\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("이미 있는 아이디"));
        MockHttpSession session = login("dad", "password1", false);
        mvc.perform(get("/api/auth/me").session(session)).andExpect(jsonPath("$.user.displayName").value("아빠"));
    }

    @Test
    void 로그인_상태_유지를_켜면_세션이_없어도_쿠키로_다시_로그인된다() throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login").with(csrf()).param("username", "mom").param("password", "owner-pass")
                .param("remember-me", "on")).andExpect(status().isOk()).andExpect(cookie().exists("remember-me")).andReturn();
        jakarta.servlet.http.Cookie remember = result.getResponse().getCookie("remember-me");
        mvc.perform(get("/api/me/library").cookie(remember)).andExpect(status().isOk());   // 새 세션 (서버 재시작과 같다)
    }

    @Test
    void 비밀번호를_바꾸면_새_비밀번호로만_로그인된다() throws Exception {
        MockHttpSession session = login("mom", "owner-pass", false);
        mvc.perform(put("/api/auth/password").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"current\":\"wrong\",\"next\":\"new-password\"}")).andExpect(status().isBadRequest());
        mvc.perform(put("/api/auth/password").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"current\":\"owner-pass\",\"next\":\"new-password\"}")).andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/login").with(csrf()).param("username", "mom").param("password", "owner-pass"))
                .andExpect(status().isUnauthorized());
        login("mom", "new-password", false);
    }

    @Test
    void 관리_API는_가족_계정이_아니라_관리자_Basic_인증() throws Exception {
        mvc.perform(get("/api/admin/jobs")).andExpect(status().isUnauthorized());
        // 가족 계정은 인증은 되지만 관리자 권한이 없어 거절된다
        mvc.perform(get("/api/admin/jobs").with(httpBasic("mom", "owner-pass"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/jobs").with(httpBasic("admin", "test"))).andExpect(status().isOk());
    }

    private MockHttpSession login(String username, String password, boolean remember) throws Exception {
        MvcResult r = mvc.perform(post("/api/auth/login").with(csrf()).param("username", username).param("password", password))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value(username)).andReturn();
        return (MockHttpSession) r.getRequest().getSession(false);
    }
}
