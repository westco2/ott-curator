package dev.seomyeongin.ott.people;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import dev.seomyeongin.ott.api.TitleQueryRepository;
import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;
import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.people.PeopleMapper.FullCredits;
import dev.seomyeongin.ott.people.PeopleMapper.Person;
import dev.seomyeongin.ott.people.PeopleMapper.PersonInfo;
import dev.seomyeongin.ott.people.PeopleMapper.Work;
import dev.seomyeongin.ott.source.tmdb.TmdbClient;

/**
 * 작품 전체 출연 · 제작진과 사람별 작품. 수집 때는 출연진을 작품당 10명만 저장하므로,
 * 화면에서 전체를 볼 때만 TMDB에서 받아 오고 잠시 기억해 둔다 (같은 작품 · 사람을 다시 열면 바로).
 */
@Service
public class PeopleService {

    static final Duration TTL = Duration.ofHours(12);
    static final int CACHE_SIZE = 500;

    /** 사람 화면: 우리 카탈로그(국내 OTT)에 있는 작품만 카드로, 나머지는 개수만 */
    public record PersonPage(int id, String name, String profilePath, String knownFor, int totalWorks,
            List<PersonTitle> titles) {
    }

    /** cast: 배역만이면 true (role이 배역 이름), 맡은 일(감독 · 각본 …)이 섞이면 false */
    public record PersonTitle(TitleCard title, String role, boolean cast) {
    }

    private record Entry(Object value, Instant at) {
    }

    private final TmdbClient tmdb;
    private final JdbcClient jdbc;
    private final TitleQueryRepository titles;
    private final Clock clock;
    private final Map<String, Entry> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
            return size() > CACHE_SIZE;
        }
    };

    public PeopleService(TmdbClient tmdb, JdbcClient jdbc, TitleQueryRepository titles, Optional<Clock> clock) {
        this.tmdb = tmdb;
        this.jdbc = jdbc;
        this.titles = titles;
        this.clock = clock.orElse(Clock.systemUTC());
    }

    /** 작품 전체 크레딧. 드라마 크리에이터는 aggregate_credits에 없어서 수집 때 저장해 둔 값을 앞에 붙인다 */
    public Optional<FullCredits> titleCredits(long titleId) {
        record Ref(TitleType type, int tmdbId) {
        }
        Optional<Ref> ref = jdbc.sql("select type, tmdb_id from title where id = ?").param(titleId)
                .query((rs, i) -> new Ref(TitleType.valueOf(rs.getString(1)), rs.getInt(2))).optional();
        return ref.map(r -> cached("credits:" + titleId, () -> {
            FullCredits full = PeopleMapper.credits(tmdb.credits(r.type(), r.tmdbId()), r.type());
            List<Person> creators = jdbc.sql("""
                    select p.id, p.name, p.profile_path from title_credit c join person p on p.id = c.person_id
                    where c.title_id = ? and c.role = 'CREATOR' order by c.ord""").param(titleId)
                    .query((rs, i) -> new Person(rs.getInt(1), rs.getString(2), rs.getString(3), "크리에이터")).list();
            if (creators.isEmpty()) {
                return full;
            }
            List<Person> crew = new ArrayList<>(creators);
            full.crew().stream().filter(p -> creators.stream().noneMatch(c -> c.id() == p.id())).forEach(crew::add);
            return new FullCredits(crew, full.cast());
        }));
    }

    public PersonPage person(int personId) {
        return cached("person:" + personId, () -> {
            PersonInfo info = PeopleMapper.person(tmdb.person(personId));
            return new PersonPage(info.id(), info.name(), info.profilePath(), info.knownFor(), info.works().size(),
                    inCatalog(info.works()));
        });
    }

    /** 우리 카탈로그에 있는 작품만, 인기순 */
    private List<PersonTitle> inCatalog(List<Work> works) {
        List<Integer> movies = works.stream().filter(w -> w.type() == TitleType.MOVIE).map(Work::tmdbId).toList();
        List<Integer> tv = works.stream().filter(w -> w.type() == TitleType.TV).map(Work::tmdbId).toList();
        if (movies.isEmpty() && tv.isEmpty()) {
            return List.of();
        }
        Map<String, Work> byKey = new HashMap<>();
        works.forEach(w -> byKey.put(w.type() + ":" + w.tmdbId(), w));
        List<TitleCard> cards = titles.cards("""
                t.poster_path is not null and t.detail_fetched_at is not null
                and ((t.type = 'MOVIE' and t.tmdb_id in (:movies)) or (t.type = 'TV' and t.tmdb_id in (:tv)))""",
                "t.tmdb_popularity desc nulls last, t.id",
                Map.of("movies", movies.isEmpty() ? List.of(-1) : movies, "tv", tv.isEmpty() ? List.of(-1) : tv),
                works.size(), 0);
        return cards.stream().map(c -> {
            Work w = byKey.get(c.type() + ":" + c.tmdbId());
            return new PersonTitle(c, w.role(), w.cast());
        }).toList();
    }

    @SuppressWarnings("unchecked")
    private synchronized <T> T cached(String key, Supplier<T> load) {
        Entry e = cache.get(key);
        Instant now = clock.instant();
        if (e != null && e.at().plus(TTL).isAfter(now)) {
            return (T) e.value();
        }
        T value = load.get();
        cache.put(key, new Entry(value, now));
        return value;
    }
}
