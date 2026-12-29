package dev.seomyeongin.ott.config;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import dev.seomyeongin.ott.TestcontainersConfiguration;

/** 상시 운영: 화면 빌드를 같은 주소에서, 화면 주소는 index.html로, 없는 API는 404 그대로 */
@SpringBootTest(properties = "ott.admin.password=test")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class WebAppConfigIntegrationTest {

    static final Path DIST = dist();

    static Path dist() {
        try {
            Path d = Files.createTempDirectory("dist");
            Files.writeString(d.resolve("index.html"), "<html>INDEX</html>");
            Files.createDirectories(d.resolve("assets"));
            Files.writeString(d.resolve("assets/app-abc.js"), "console.log(1)");
            Files.writeString(d.resolve("manifest.webmanifest"), "{}");
            return d;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("ott.web.dist", DIST::toString);
    }

    @Autowired
    MockMvc mvc;

    @Test
    void 화면_파일과_화면_주소() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/index.html")).andExpect(status().isOk()).andExpect(content().string(containsString("INDEX")));
        mvc.perform(get("/title/123")).andExpect(status().isOk()).andExpect(content().string(containsString("INDEX")))
                .andExpect(header().string("Cache-Control", "no-cache"));
        mvc.perform(get("/assets/app-abc.js")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("immutable")));
        mvc.perform(get("/manifest.webmanifest")).andExpect(status().isOk()).andExpect(content().string("{}"));
    }

    @Test
    void 없는_API와_파일은_404() throws Exception {
        mvc.perform(get("/api/nope")).andExpect(status().isNotFound());
        mvc.perform(get("/assets/missing.js")).andExpect(status().isNotFound());
        mvc.perform(get("/api/providers")).andExpect(status().isOk());
    }
}
