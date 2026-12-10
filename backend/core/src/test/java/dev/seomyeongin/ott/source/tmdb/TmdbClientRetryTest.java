package dev.seomyeongin.ott.source.tmdb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.channels.UnresolvedAddressException;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import dev.seomyeongin.ott.config.OttProperties;
import dev.seomyeongin.ott.config.OttProperties.ConnectRetry;

class TmdbClientRetryTest {

    static final String BASE = "https://api.tmdb.test/3";
    static final String PERSON = BASE + "/person/1";

    MockRestServiceServer server;

    TmdbClient client(int maxRetries, Duration... connectWaits) {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        OttProperties.Tmdb tmdb = new OttProperties.Tmdb("test-key", BASE, "KR", "ko-KR", 1000, maxRetries, List.of(),
                "flatrate", 500, 7, new ConnectRetry(List.of(connectWaits)));
        return new TmdbClient(builder, new OttProperties(false, null, tmdb, null, null, null, null));
    }

    void expectPerson(ResponseCreator response) {
        server.expect(requestTo(startsWith(PERSON))).andRespond(response);
    }

    @Test
    void 연결이_몇_번_안_돼도_기다렸다_다시_시도해_결과를_돌려준다() {
        // max-retries가 0이어도 연결 오류는 connect-retry 횟수만큼 다시 시도한다
        TmdbClient tmdb = client(0, Duration.ofMillis(10), Duration.ofMillis(10), Duration.ofMillis(10));
        expectPerson(withException(new ConnectException("Connection refused")));
        expectPerson(withException(new IOException("connect failed", new SocketException("Network is unreachable"))));
        expectPerson(withException(new UnknownHostException("api.tmdb.test")));
        expectPerson(withSuccess("{\"id\":1,\"name\":\"봉준호\"}", MediaType.APPLICATION_JSON));

        assertThat(tmdb.person(1).get("name").asString()).isEqualTo("봉준호");
        server.verify();
    }

    @Test
    void 연결_오류가_설정한_횟수를_넘기면_예외로_실패한다() {
        TmdbClient tmdb = client(3, Duration.ofMillis(10), Duration.ofMillis(10));
        for (int i = 0; i < 3; i++) {
            expectPerson(withException(new ConnectException("Connection refused")));
        }

        assertThatThrownBy(() -> tmdb.person(1)).isInstanceOf(TmdbApiException.class)
                .hasMessageContaining("연결 실패").hasRootCauseInstanceOf(ConnectException.class);
        server.verify();
    }

    @Test
    void 연결_재시도를_켜지_않으면_지금처럼_max_retries만큼_짧게_시도한다() {
        // 웹 서버(사용자 요청)의 기본 동작: connect-retry 없음 → 500ms 뒤 한 번 더, 그다음 실패
        TmdbClient tmdb = client(1);
        expectPerson(withException(new ConnectException("Connection refused")));
        expectPerson(withException(new ConnectException("Connection refused")));

        long start = System.nanoTime();
        assertThatThrownBy(() -> tmdb.person(1)).isInstanceOf(TmdbApiException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(450), Duration.ofSeconds(5));
        server.verify();
    }

    @Test
    void 응답_429와_5xx는_지금처럼_짧은_간격과_Retry_After를_따른다() {
        // 연결 재시도 간격(30초)이 섞이면 이 테스트가 30초를 넘긴다
        TmdbClient tmdb = client(3, Duration.ofSeconds(30));
        expectPerson(withStatus(HttpStatus.SERVICE_UNAVAILABLE));                      // 500ms 뒤
        expectPerson(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "2"));   // 1s 대신 2s 뒤
        expectPerson(withSuccess("{\"id\":1}", MediaType.APPLICATION_JSON));

        long start = System.nanoTime();
        assertThat(tmdb.person(1).get("id").asInt()).isEqualTo(1);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(2400), Duration.ofSeconds(10));
        server.verify();
    }

    @Test
    void 연결_오류는_감싸여_와도_원인을_따라가_가려낸다() {
        assertThat(ConnectRetry.isConnectFailure(new IOException("x", new UnresolvedAddressException()))).isTrue();
        assertThat(ConnectRetry.isConnectFailure(new SocketException("Connection reset"))).isFalse();
        assertThat(ConnectRetry.isConnectFailure(new SocketTimeoutException("Read timed out"))).isFalse();
    }
}
