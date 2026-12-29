package dev.seomyeongin.ott.source.tmdb;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import dev.seomyeongin.ott.domain.Monetization;
import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.source.tmdb.TitleDetail.Credit.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class TmdbDetailMapperTest {

    static JsonNode fixture(String name) throws IOException {
        try (InputStream in = TmdbDetailMapperTest.class.getResourceAsStream("/tmdb/" + name)) {
            return JsonMapper.builder().build().readTree(in);
        }
    }

    @Test
    void 영화_상세를_공통_형태로_바꾼다() throws IOException {
        TitleDetail d = TmdbDetailMapper.map(1L, TitleType.MOVIE, fixture("movie-detail.json"), "KR");

        assertThat(d.tmdbId()).isEqualTo(496243);
        assertThat(d.titleKo()).isEqualTo("기생충");
        assertThat(d.imdbId()).isEqualTo("tt6751668");
        assertThat(d.releaseDate()).isEqualTo(LocalDate.of(2019, 5, 30));
        assertThat(d.runtimeMinutes()).isEqualTo(132);
        assertThat(d.seasonCount()).isNull();
        assertThat(d.originCountries()).containsExactly("KR");
        assertThat(d.voteAverage()).isEqualTo(8.5);
        assertThat(d.genres()).extracting(TitleDetail.Named::name).containsExactly("코미디", "스릴러");
        assertThat(d.keywords()).extracting(TitleDetail.Named::name).containsExactly("class", "plot twist");
    }

    @Test
    void 영어_제목은_미국_표기를_먼저_쓰고_비어_있으면_null() throws IOException {
        assertThat(TmdbDetailMapper.map(1L, TitleType.MOVIE, fixture("movie-detail.json"), "KR").titleEn()).isEqualTo("Parasite");
        assertThat(TmdbDetailMapper.map(2L, TitleType.TV, fixture("tv-detail.json"), "KR").titleEn()).isEqualTo("Squid Game");

        JsonNode english = JsonMapper.builder().build().readTree("""
                {"id":603,"title":"매트릭스","original_title":"The Matrix",
                 "translations":{"translations":[{"iso_3166_1":"US","iso_639_1":"en","data":{"title":""}}]}}
                """);
        assertThat(TmdbDetailMapper.map(3L, TitleType.MOVIE, english, "KR").titleEn()).isNull();
    }

    @Test
    void 영화_감독은_중복을_빼고_촬영감독은_제외하며_출연진은_10명까지() throws IOException {
        TitleDetail d = TmdbDetailMapper.map(1L, TitleType.MOVIE, fixture("movie-detail.json"), "KR");

        assertThat(d.credits()).filteredOn(c -> c.role() == Role.DIRECTOR)
                .extracting(TitleDetail.Credit::name).containsExactly("봉준호");
        assertThat(d.credits()).filteredOn(c -> c.role() == Role.CAST).hasSize(TmdbDetailMapper.MAX_CAST)
                .first().satisfies(c -> {
                    assertThat(c.name()).isEqualTo("송강호");
                    assertThat(c.character()).isEqualTo("기택");
                    assertThat(c.order()).isZero();
                });
    }

    @Test
    void 지정한_지역의_OTT만_제공방식과_함께_가져온다() throws IOException {
        TitleDetail d = TmdbDetailMapper.map(1L, TitleType.MOVIE, fixture("movie-detail.json"), "KR");

        assertThat(d.providers()).containsExactlyInAnyOrder(
                new TitleDetail.ProviderOffer(8, Monetization.FLATRATE),
                new TitleDetail.ProviderOffer(356, Monetization.FLATRATE),
                new TitleDetail.ProviderOffer(3, Monetization.RENT));   // "link"는 제공 방식이 아니라 무시, US는 제외
    }

    @Test
    void 빈_리뷰는_건너뛴다() throws IOException {
        TitleDetail d = TmdbDetailMapper.map(1L, TitleType.MOVIE, fixture("movie-detail.json"), "KR");

        assertThat(d.reviews()).singleElement().satisfies(r -> {
            assertThat(r.externalId()).isEqualTo("rev1");
            assertThat(r.createdAt()).isNotNull();
        });
    }

    @Test
    void 따로_받은_리뷰_응답을_쓴다() throws IOException {
        JsonNode reviewsPage = JsonMapper.builder().build().readTree("""
                {"page":1,"results":[
                  {"id":"en1","author":"a","content":"Great.","url":"u1","created_at":"2024-01-02T03:04:05.000Z"},
                  {"id":"en2","author":"b","content":"Meh.","url":"u2","created_at":"2024-02-02T03:04:05.000Z"}]}
                """);

        TitleDetail d = TmdbDetailMapper.map(1L, TitleType.MOVIE, fixture("movie-detail.json"), reviewsPage, "KR");

        assertThat(d.reviews()).extracting(TitleDetail.Review::externalId).containsExactly("en1", "en2");
    }

    @Test
    void 드라마는_필드_이름과_출연진_구조가_다르다() throws IOException {
        TitleDetail d = TmdbDetailMapper.map(2L, TitleType.TV, fixture("tv-detail.json"), "KR");

        assertThat(d.titleKo()).isEqualTo("오징어 게임");
        assertThat(d.releaseDate()).isEqualTo(LocalDate.of(2021, 9, 17));
        assertThat(d.runtimeMinutes()).isEqualTo(55);   // episode_run_time의 0은 건너뜀
        assertThat(d.seasonCount()).isEqualTo(3);
        assertThat(d.episodeCount()).isEqualTo(22);
        assertThat(d.keywords()).extracting(TitleDetail.Named::name).containsExactly("survival");
        assertThat(d.credits()).filteredOn(c -> c.role() == Role.CREATOR)
                .extracting(TitleDetail.Credit::name).containsExactly("황동혁");
        assertThat(d.credits()).filteredOn(c -> c.role() == Role.CAST)
                .extracting(TitleDetail.Credit::character).containsExactly("성기훈", "조상우");
        assertThat(d.providers()).contains(new TitleDetail.ProviderOffer(1796, Monetization.ADS));
    }

    @Test
    void 드라마는_시즌별_점수를_가져오고_투표가_없는_0점은_null로() throws IOException {
        TitleDetail d = TmdbDetailMapper.map(2L, TitleType.TV, fixture("tv-detail.json"), "KR");

        assertThat(d.seasons()).extracting(TitleDetail.Season::number).containsExactly(0, 1, 2, 3);
        assertThat(d.seasons().get(1)).isEqualTo(new TitleDetail.Season(1, "시즌 1", LocalDate.of(2021, 9, 17), 9, 7.9));
        assertThat(d.seasons().get(0).voteAverage()).isNull();
        assertThat(d.seasons().get(3).voteAverage()).isNull();
        assertThat(d.seasons().get(3).airDate()).isNull();

        assertThat(TmdbDetailMapper.map(1L, TitleType.MOVIE, fixture("movie-detail.json"), "KR").seasons()).isEmpty();
    }
}
