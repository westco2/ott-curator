package dev.seomyeongin.ott.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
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

import dev.seomyeongin.ott.TestcontainersConfiguration;

/** 체험 계정: 버튼으로 로그인 · 처음 좋아요 · 초기화 · 비밀번호 변경 막기 */
@SpringBootTest(properties = { "ott.admin.password=test", "ott.auth.demo-enabled=true" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DemoAccountIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    DemoAccount demo;

    @BeforeEach
    void seed() {
        jdbc.execute("truncate title, user_reaction cascade");
        for (int i = 0; i < 6; i++) {
            String type = i < 3 ? "TV" : "MOVIE";
            long id = jdbc.queryForObject("""
                    insert into title (type, tmdb_id, title_ko, poster_path, tmdb_popularity, detail_fetched_at)
                    values (?, ?, ?, '/p.jpg', ?, now()) returning id""", Long.class, type, 100 + i, "작품" + i, 100 - i);
            jdbc.update("insert into rating_raw (title_id, source, score, vote_count) values (?, 'TMDB', 8, 5000)", id);
        }
        demo.reset();
    }

    @Test
    void 체험_계정으로_로그인하면_좋아요가_미리_들어_있다() throws Exception {
        mvc.perform(get("/api/auth/me")).andExpect(jsonPath("$.demoAvailable").value(true));
        MockHttpSession session = (MockHttpSession) mvc.perform(post("/api/auth/demo").with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value("demo"))
                .andExpect(cookie().doesNotExist("remember-me"))
                .andReturn().getRequest().getSession(false);
        mvc.perform(get("/api/me/library").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.liked.length()").value(5));
    }

    @Test
    void 누가_무엇을_눌렀든_초기화하면_처음_상태() throws Exception {
        long demoId = demo.principal().id();
        jdbc.update("delete from user_reaction where user_id = ?", demoId);
        jdbc.update("insert into user_watched (user_id, title_id) select ?, id from title limit 2", demoId);
        demo.reset();
        assertThat(jdbc.queryForObject("select count(*) from user_reaction where user_id = ?", Integer.class, demoId)).isEqualTo(5);
        assertThat(jdbc.queryForObject("select count(*) from user_watched where user_id = ?", Integer.class, demoId)).isZero();
    }

    @Test
    void 체험_계정은_비밀번호_로그인도_비밀번호_변경도_안_된다() throws Exception {
        mvc.perform(post("/api/auth/login").with(csrf()).param("username", "demo").param("password", "{noop}!demo-no-password-login"))
                .andExpect(status().isUnauthorized());
        MockHttpSession session = (MockHttpSession) mvc.perform(post("/api/auth/demo").with(csrf()))
                .andReturn().getRequest().getSession(false);
        mvc.perform(put("/api/auth/password").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"current\":\"x\",\"next\":\"newpassword\"}")).andExpect(status().isBadRequest());
    }
}
