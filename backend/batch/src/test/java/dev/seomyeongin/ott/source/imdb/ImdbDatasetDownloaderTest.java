package dev.seomyeongin.ott.source.imdb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

import dev.seomyeongin.ott.config.OttProperties;
import dev.seomyeongin.ott.config.OttProperties.ConnectRetry;

class ImdbDatasetDownloaderTest {

    @TempDir
    Path dataDir;
    final HttpClient http = mock(HttpClient.class);

    ImdbDatasetDownloader downloader(Duration... connectWaits) {
        OttProperties.Imdb imdb = new OttProperties.Imdb(true, "https://imdb.test/title.ratings.tsv.gz",
                "https://imdb.test/title.episode.tsv.gz", dataDir, new ConnectRetry(List.of(connectWaits)));
        return new ImdbDatasetDownloader(new OttProperties(false, null, null, imdb, null, null, null), http);
    }

    static HttpResponse<?> response(int status, String body) {
        HttpResponse<?> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        doReturn(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))).when(response).body();
        return response;
    }

    /** JDK HttpClient가 인터넷이 끊겼을 때 던지는 모양 (ConnectException에 원인이 감싸여 온다) */
    static ConnectException unresolved() {
        ConnectException e = new ConnectException();
        e.initCause(new UnresolvedAddressException());
        return e;
    }

    @Test
    void 연결이_몇_번_안_돼도_기다렸다_다시_시도해_받는다() throws Exception {
        ImdbDatasetDownloader imdb = downloader(Duration.ofMillis(10), Duration.ofMillis(10), Duration.ofMillis(10));
        HttpResponse<?> ok = response(200, "tconst\taverageRating\n");
        doThrow(unresolved())
                .doThrow(new ConnectException("Network is unreachable"))
                .doThrow(new IOException("connect", new SocketException("Network is unreachable")))
                .doReturn(ok)
                .when(http).send(any(), any());

        Path file = imdb.downloadRatings();

        assertThat(Files.readString(file)).isEqualTo("tconst\taverageRating\n");
        verify(http, times(4)).send(any(), any());
    }

    @Test
    void 연결_오류가_설정한_횟수를_넘기면_예외로_실패한다() throws Exception {
        ImdbDatasetDownloader imdb = downloader(Duration.ofMillis(10), Duration.ofMillis(10));
        doThrow(unresolved()).when(http).send(any(), any());

        assertThatThrownBy(imdb::downloadRatings).isInstanceOf(ConnectException.class);
        verify(http, times(3)).send(any(), any());
        assertThat(imdb.ratingsFile()).doesNotExist();
    }

    @Test
    void 연결_재시도를_켜지_않으면_지금처럼_바로_실패한다() throws Exception {
        ImdbDatasetDownloader imdb = downloader();
        doThrow(unresolved()).when(http).send(any(), any());

        assertThatThrownBy(imdb::downloadRatings).isInstanceOf(ConnectException.class);
        verify(http, times(1)).send(any(), any());
    }

    @Test
    void HTTP_오류_응답은_다시_시도하지_않는다() throws Exception {
        ImdbDatasetDownloader imdb = downloader(Duration.ofMillis(10));
        HttpResponse<?> unavailable = response(503, "");
        doReturn(unavailable).when(http).send(any(), any());

        assertThatThrownBy(imdb::downloadRatings).isInstanceOf(IOException.class).hasMessageContaining("HTTP 503");
        verify(http, times(1)).send(any(), any());
    }

    @Test
    void 긴_연결_재시도는_작업_서버_설정에만_있다() throws IOException {
        List<Duration> batchWaits = List.of(Duration.ofSeconds(20), Duration.ofSeconds(40), Duration.ofSeconds(80));
        assertThat(connectRetry("application.yml", "ott.tmdb.connect-retry").waits()).isEqualTo(batchWaits);
        assertThat(connectRetry("application.yml", "ott.imdb.connect-retry").waits()).isEqualTo(batchWaits);
        // 웹 서버도 읽는 공통 설정에는 없어야 한다 (있으면 웹 서버가 길게 기다리고, import라 작업 서버 값도 덮어쓴다)
        assertThat(connectRetry("ott-common.yml", "ott.tmdb.connect-retry").waits()).isEmpty();
        assertThat(connectRetry("ott-common.yml", "ott.imdb.connect-retry").waits()).isEmpty();
    }

    static ConnectRetry connectRetry(String resource, String prefix) throws IOException {
        var sources = new YamlPropertySourceLoader().load(resource, new ClassPathResource(resource));
        return new Binder(ConfigurationPropertySources.from(sources)).bind(prefix, ConnectRetry.class)
                .orElse(ConnectRetry.NONE);
    }
}
