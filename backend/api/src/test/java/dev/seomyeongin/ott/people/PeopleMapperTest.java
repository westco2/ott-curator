package dev.seomyeongin.ott.people;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.people.PeopleMapper.Person;
import dev.seomyeongin.ott.people.PeopleMapper.Work;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PeopleMapperTest {

    private static JsonNode json(String s) {
        return JsonMapper.builder().build().readTree(s);
    }

    @Test
    void 영화_제작진은_감독_각본_등만_사람마다_한_줄로() {
        var credits = PeopleMapper.credits(json("""
                {"crew": [
                  {"id": 2, "name": "작가", "job": "Screenplay"},
                  {"id": 1, "name": "봉준호", "job": "Screenplay", "profile_path": "/b.jpg"},
                  {"id": 1, "name": "봉준호", "job": "Director", "profile_path": "/b.jpg"},
                  {"id": 3, "name": "프로듀서", "job": "Producer"},
                  {"id": 4, "name": "음악감독", "job": "Original Music Composer"}],
                 "cast": [
                  {"id": 10, "name": "송강호", "character": "기택"},
                  {"id": 11, "name": "이선균", "character": ""},
                  {"id": 10, "name": "송강호", "character": "중복"}]}"""), TitleType.MOVIE);
        assertThat(credits.crew()).extracting(Person::name, Person::role)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("봉준호", "감독 · 각본"),
                        org.assertj.core.groups.Tuple.tuple("작가", "각본"),
                        org.assertj.core.groups.Tuple.tuple("음악감독", "음악"));
        assertThat(credits.crew().getFirst().profilePath()).isEqualTo("/b.jpg");
        assertThat(credits.cast()).extracting(Person::name).containsExactly("송강호", "이선균");
        assertThat(credits.cast().get(1).role()).isNull();
    }

    @Test
    void 드라마는_시즌_전체_배역과_회차_많은_감독부터() {
        var credits = PeopleMapper.credits(json("""
                {"crew": [
                  {"id": 1, "name": "한 회 감독", "jobs": [{"job": "Director"}], "total_episode_count": 1},
                  {"id": 2, "name": "메인 감독", "jobs": [{"job": "Director"}], "total_episode_count": 9}],
                 "cast": [{"id": 10, "name": "이정재", "roles": [{"character": "성기훈"}]}]}"""), TitleType.TV);
        assertThat(credits.crew()).extracting(Person::name).containsExactly("메인 감독", "한 회 감독");
        assertThat(credits.cast().getFirst().role()).isEqualTo("성기훈");
    }

    @Test
    void 사람의_작품은_토크쇼와_본인_출연을_빼고_같은_작품은_합친다() {
        var info = PeopleMapper.person(json("""
                {"id": 21684, "name": "봉준호", "known_for_department": "Directing", "profile_path": "/p.jpg",
                 "combined_credits": {
                  "cast": [
                    {"media_type": "tv", "id": 1, "character": "Self", "genre_ids": [18]},
                    {"media_type": "tv", "id": 2, "character": "게스트", "genre_ids": [10767]},
                    {"media_type": "movie", "id": 496243, "character": "카메오", "popularity": 30}],
                  "crew": [
                    {"media_type": "movie", "id": 496243, "job": "Director", "popularity": 30},
                    {"media_type": "movie", "id": 496243, "job": "Producer"},
                    {"media_type": "movie", "id": 110415, "job": "Screenplay", "popularity": 20}]}}"""));
        assertThat(info.knownFor()).isEqualTo("감독");
        assertThat(info.works()).extracting(Work::tmdbId, Work::role)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(496243, "카메오 · 감독"),
                        org.assertj.core.groups.Tuple.tuple(110415, "각본"));
    }
}
