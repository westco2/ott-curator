package dev.seomyeongin.ott.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * 상시 운영: 화면 빌드(frontend/dist)를 API와 같은 주소에서 제공한다 (OTT_WEB_DIST로 폴더를 지정했을 때만).
 * 파일이 있으면 그 파일, 없는 경로(/title/123 같은 화면 주소)는 index.html → 화면 라우터가 처리한다.
 * /api/**는 컨트롤러가 먼저 받으므로 여기로 오지 않고, 없는 API 주소가 index.html로 가지 않게 막는다.
 * 해시가 붙은 assets/는 1년 캐시, index.html 등은 매번 확인 (새로 배포하면 바로 반영).
 */
@Configuration
public class WebAppConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(WebAppConfig.class);

    private final String dist;

    public WebAppConfig(@Value("${ott.web.dist:}") String dist) {
        this.dist = dist == null ? "" : dist.strip();
    }

    /** 빈 경로("/")는 리소스 핸들러가 받지 않으므로 index.html로 넘긴다 */
    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        if (!dist.isEmpty()) {
            registry.addViewController("/").setViewName("forward:/index.html");
        }
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (dist.isEmpty()) {
            return;
        }
        Path root = Path.of(dist).toAbsolutePath().normalize();
        if (!Files.isRegularFile(root.resolve("index.html"))) {
            log.warn("화면 빌드가 없어요: {} (frontend에서 npm run build)", root);
            return;
        }
        String location = root.toUri().toString();
        registry.addResourceHandler("/assets/**").addResourceLocations(location + "assets/")
                .setCacheControl(CacheControl.maxAge(java.time.Duration.ofDays(365)).cachePublic().immutable());
        registry.addResourceHandler("/**").addResourceLocations(location)
                .setCacheControl(CacheControl.noCache())
                .resourceChain(false)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String path, Resource location) throws IOException {
                        Resource found = super.getResource(path, location);
                        if (found != null) {
                            return found;
                        }
                        if (path.startsWith("api/") || path.startsWith("assets/")) {
                            return null;   // 없는 API · 파일은 404 그대로
                        }
                        return new FileSystemResource(root.resolve("index.html"));
                    }
                });
        log.info("화면 제공: {}", root);
    }
}
