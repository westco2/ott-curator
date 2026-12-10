package dev.seomyeongin.ott.source.imdb;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import dev.seomyeongin.ott.config.OttProperties;
import dev.seomyeongin.ott.config.OttProperties.ConnectRetry;

/**
 * IMDb 공식 데이터셋(비상업용 라이선스)을 내려받는다. IMDb가 하루에 한 번 갱신하므로
 * 받은 지 12시간이 안 된 파일은 다시 받지 않는다. 임시 파일에 받은 뒤 옮겨서 반쯤 받은 파일이 남지 않게 한다.
 * 연결 자체가 안 되면(인터넷이 잠깐 끊김) ott.imdb.connect-retry.waits 간격으로 다시 시도한다. HTTP 오류 응답은 다시 시도하지 않는다.
 */
@Component
public class ImdbDatasetDownloader {

    private static final Logger log = LoggerFactory.getLogger(ImdbDatasetDownloader.class);
    static final Duration FRESH_FOR = Duration.ofHours(12);

    private final OttProperties.Imdb props;
    private final HttpClient http;

    @Autowired
    public ImdbDatasetDownloader(OttProperties props) {
        this(props, HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20))
                .build());
    }

    ImdbDatasetDownloader(OttProperties props, HttpClient http) {
        this.props = props.imdb();
        this.http = http;
    }

    public Path ratingsFile() {
        return props.dataDir().resolve("imdb/title.ratings.tsv.gz");
    }

    public Path episodesFile() {
        return props.dataDir().resolve("imdb/title.episode.tsv.gz");
    }

    public Path downloadRatings() throws IOException, InterruptedException {
        return download(props.ratingsUrl(), ratingsFile());
    }

    public Path downloadEpisodes() throws IOException, InterruptedException {
        return download(props.episodesUrl(), episodesFile());
    }

    private Path download(String url, Path target) throws IOException, InterruptedException {
        if (Files.exists(target)
                && Files.getLastModifiedTime(target).toInstant().isAfter(Instant.now().minus(FRESH_FOR))) {
            log.info("IMDb 파일이 최신이라 다시 받지 않습니다: {}", target);
            return target;
        }
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName() + ".part");
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(5))
                .GET().build();
        HttpResponse<InputStream> response = sendWithRetry(request);
        if (response.statusCode() != 200) {
            throw new IOException("IMDb 데이터셋 다운로드 실패: HTTP " + response.statusCode());
        }
        try (InputStream in = response.body()) {
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        log.info("IMDb 파일 다운로드 완료: {} ({} KB)", target, Files.size(target) / 1024);
        return target;
    }

    private HttpResponse<InputStream> sendWithRetry(HttpRequest request) throws IOException, InterruptedException {
        List<Duration> waits = props.connectRetry().waits();
        for (int attempt = 0; ; attempt++) {
            try {
                return http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (IOException e) {
                if (attempt >= waits.size() || !ConnectRetry.isConnectFailure(e)) {
                    throw e;
                }
                log.warn("IMDb 데이터셋 연결 안 됨, 재시도 {}/{} ({}ms 후): {}", attempt + 1, waits.size(),
                        waits.get(attempt).toMillis(), e.toString());
                Thread.sleep(waits.get(attempt));
            }
        }
    }
}
