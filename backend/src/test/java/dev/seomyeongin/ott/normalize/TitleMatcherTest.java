package dev.seomyeongin.ott.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.normalize.TitleMatcher.Candidate;
import dev.seomyeongin.ott.normalize.TitleMatcher.External;

class TitleMatcherTest {

    final Candidate parasite = new Candidate(1, "기생충", "기생충", 2019, TitleType.MOVIE, Set.of("봉준호"));

    @Test
    void 제목_연도_감독_종류가_모두_맞으면_자동_연결() {
        double score = TitleMatcher.score(new External("기생충", null, 2019, TitleType.MOVIE, Set.of("봉준호")), parasite);
        assertThat(score).isEqualTo(1.0);
    }

    @Test
    void 개봉_연도가_1년_다르고_감독을_몰라도_제목이_같으면_자동_연결() {
        double score = TitleMatcher.score(new External("기생충", null, 2020, TitleType.MOVIE, null), parasite);
        assertThat(score).isGreaterThanOrEqualTo(TitleMatcher.AUTO_MATCH_THRESHOLD);
    }

    @Test
    void 같은_제목이라도_연도와_감독이_다르면_확인_대기() {
        double score = TitleMatcher.score(new External("기생충", null, 1982, TitleType.MOVIE, Set.of("김기영")), parasite);
        assertThat(score).isLessThan(TitleMatcher.AUTO_MATCH_THRESHOLD);
    }

    @Test
    void 원제로도_맞춘다() {
        Candidate candidate = new Candidate(2, "괴물", "thehost", 2006, TitleType.MOVIE, Set.of());
        double score = TitleMatcher.score(new External("The Host", "The Host", 2006, TitleType.MOVIE, null), candidate);
        assertThat(score).isGreaterThanOrEqualTo(TitleMatcher.AUTO_MATCH_THRESHOLD);
    }

    @Test
    void 제목이_다르면_나머지가_맞아도_0_5를_넘지_않는다() {
        double score = TitleMatcher.score(new External("살인의 추억", null, 2019, TitleType.MOVIE, Set.of("봉준호")), parasite);
        assertThat(score).isLessThanOrEqualTo(0.5);
    }
}
