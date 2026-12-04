package dev.seomyeongin.ott.api;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;

/**
 * 홈 화면의 가로 줄들. 맨 위는 넷플릭스 공식 한국 TOP 10, 그 아래는 주제별 줄. 줄은 여기서 정의하고(제목 · 조건 · 정렬), 화면은 받은 순서대로 그리기만 한다.
 * 줄에 들어갈 작품이 너무 적으면 그 줄은 뺀다.
 */
@Service
public class HomeRows {

    /** TOP10: 순위 숫자를 크게 보여주는 줄, ROW: 일반 줄 */
    public enum Kind { TOP10, ROW }

    /**
     * ranks: TOP10 줄에서 각 작품의 실제 순위 (연결 안 된 작품이 빠지면 1, 2, 4…처럼 건너뛸 수 있다).
     * missing: TOP10 줄에서 작품을 보여 줄 수 없는 순위 → 화면은 그 자리에 이유를 적은 빈 카드를 끼운다.
     * seasons: TOP10 줄에서 같은 작품의 여러 시즌이 함께 올랐을 때 카드마다 어느 시즌인지 (items와 같은 순서, 아니면 null)
     */
    public record Row(String key, String title, String subtitle, Kind kind, List<TitleCard> items, List<Integer> ranks,
            List<Missing> missing, List<String> seasons) {

        Row(String key, String title, String subtitle, Kind kind, List<TitleCard> items, List<Integer> ranks) {
            this(key, title, subtitle, kind, items, ranks, null, null);
        }
    }

    /** TOP 10 한 순위 (넷플릭스 제목 · 시즌 → 연결된 작품 또는 못 찾은 이유) */
    record Entry(int rank, String showTitle, String seasonTitle, Long titleId, String miss) {
    }

    /** TOP 10에 올랐지만 카드로 보여 줄 수 없는 작품 (넷플릭스 영어 제목, 짧은 상태, 이유) */
    public record Missing(int rank, String showTitle, String status, String reason) {
    }

    record Def(String key, String title, String subtitle, String where, String orderBy) {
    }

    /** 한 번에 보내는 줄 묶음. hasMore면 offset + rows.size()부터 다시 요청한다. */
    public record Page(List<Row> rows, boolean hasMore, LocalDate day) {
    }

    static final int ROW_SIZE = 20;
    /** 줄마다 상위 이만큼 중에서 그날그날 ROW_SIZE개를 뽑아 매일 다른 작품이 보이게 한다 */
    static final int ROW_POOL = 40;
    static final int MIN_ITEMS = 5;
    /** 하루에 보여 줄 주제 줄 수 (매일 순서 · 구성이 바뀐다) */
    static final int DAILY_THEMES = 24;
    /** 계산한 홈을 이 시간 동안 다시 쓴다 (줄 수십 개를 매번 조회하지 않도록) */
    static final java.time.Duration CACHE_TTL = java.time.Duration.ofMinutes(30);

    /** 홈에는 포스터가 있고 상세까지 받은 작품만 */
    static final String BASE = "t.detail_fetched_at is not null and t.poster_path is not null";
    private static final String POPULAR = "t.tmdb_popularity desc nulls last, t.id";
    private static final String BEST = "q.quality_score desc nulls last, t.tmdb_popularity desc nulls last, t.id";
    /** 평점순 줄에서 표가 너무 적은 작품은 뺀다 */
    private static final String ENOUGH_VOTES = """
            exists (select 1 from rating_raw r where r.title_id = t.id and r.vote_count >=
                    case r.source when 'IMDB' then 1000 else 100 end)""";
    private static final String KR = "'KR' = any(t.origin_countries)";
    private static final String MOVIE = "t.type = 'MOVIE'";
    private static final String TV = "t.type = 'TV'";

    /** 항상 맨 위에 (넷플릭스 TOP 10 바로 아래) */
    private static final List<Def> FIXED = List.of(
            new Def("new-movies", "새로 나온 영화", "최근 90일 안에 개봉한 영화",
                    MOVIE + " and t.release_date between current_date - 90 and current_date", POPULAR),
            new Def("new-series", "새로 시작한 드라마", "최근 90일 안에 첫 방영",
                    TV + " and t.release_date between current_date - 90 and current_date", POPULAR),
            new Def("new-seasons", "새 시즌 공개", "최근 90일 안에 새 시즌이 나온 드라마", TV + """
                     and exists (select 1 from title_season s where s.title_id = t.id
                        and s.season_number > 1 and s.air_date between current_date - 90 and current_date)""",
                    POPULAR),
            // OTT에 새로 올라온 작품: 제공 정보를 처음 본 날 기준. 맨 처음 한꺼번에 수집한 날은 '새로 들어온' 게 아니라 뺀다.
            // 상세는 detail-refresh-days(7일)마다 다시 받으므로 새로 들어온 걸 알아채는 데 최대 그만큼 걸린다
            new Def("new-on-ott", "OTT에 새로 들어온 작품", "최근 2주 안에 구독형 OTT에 올라온 작품", """
                    exists (select 1 from title_provider tp where tp.title_id = t.id and tp.monetization = 'FLATRATE'
                        and tp.first_seen_at >= now() - interval '14 days'
                        and tp.first_seen_at >= (select min(first_seen_at) from title_provider) + interval '1 day')""",
                    "(select max(tp.first_seen_at) from title_provider tp where tp.title_id = t.id"
                            + " and tp.monetization = 'FLATRATE') desc, " + POPULAR));

    /** 아이 · 부모님과 볼 줄에서 빼는 작품 (CAUTION 태그 · 성인 · 공포).
     * THEMES보다 먼저 선언해야 한다 (정적 필드는 위에서부터 초기화) */
    private static final String FAMILY_SAFE = "not " + any("violence_heavy", "sexual_content", "adult", "gore", "mood_scary");

    /** 매일 섞어서 DAILY_THEMES개를 고르는 주제 줄 */
    private static final List<Def> THEMES = List.of(
            new Def("korean-series", "평점 높은 한국 드라마", null, TV + " and " + KR + " and " + ENOUGH_VOTES, BEST),
            new Def("korean-movies", "평점 높은 한국 영화", null, MOVIE + " and " + KR + " and " + ENOUGH_VOTES, BEST),
            new Def("major-awards", "주요 시상식 수상작", "아카데미 · 칸 · 에미 · 백상 등 (위키데이터)",
                    "exists (select 1 from title_award a where a.title_id = t.id and a.result = 'WON' and a.ceremony is not null)",
                    "(select count(distinct a.award_qid) from title_award a where a.title_id = t.id and a.result = 'WON' "
                            + "and a.ceremony is not null) desc, " + BEST),
            new Def("oscar", "아카데미 수상작", null,
                    "exists (select 1 from title_award a where a.title_id = t.id and a.result = 'WON' and a.ceremony = '아카데미상')", BEST),
            new Def("baeksang", "백상 · 청룡이 인정한 작품", null,
                    "exists (select 1 from title_award a where a.title_id = t.id and a.ceremony in ('백상예술대상', '청룡상', '대종상'))", BEST),
            new Def("review-favorites", "리뷰 호평작", "리뷰 분석에서 호평이 많은 작품",
                    "exists (select 1 from title_review_summary s where s.title_id = t.id and s.review_count >= 5 "
                            + "and s.wilson >= 0.6)",
                    "(select s.wilson from title_review_summary s where s.title_id = t.id) desc, t.id"),
            new Def("hidden-gems", "숨은 명작", "평점은 높은데 덜 알려진 작품",
                    "q.quality_score >= 0.9 and q.popularity_pct < 0.5", BEST),
            new Def("recent-best", "최근 3년 명작", null,
                    "t.release_date >= current_date - 365 * 3 and " + ENOUGH_VOTES, BEST),
            new Def("classics", "시대를 넘은 명작", "2000년 이전 작품", "t.release_date < '2000-01-01' and " + ENOUGH_VOTES, BEST),
            new Def("us-series", "미드 명작", null, TV + " and 'US' = any(t.origin_countries) and " + ENOUGH_VOTES, BEST),
            new Def("jp-drama", "일본 드라마 · 영화", null,
                    "'JP' = any(t.origin_countries) and not " + tag("anime") + " and " + ENOUGH_VOTES, BEST),
            new Def("anime", "일본 애니 명작", null, tag("anime") + " and " + ENOUGH_VOTES, BEST),
            new Def("kr-romance", "설레는 한국 로맨스", null, KR + " and " + tag("mood_romantic") + " and " + ENOUGH_VOTES, BEST),
            new Def("romcom", "로맨틱 코미디", null, tag("romcom") + " and " + ENOUGH_VOTES, BEST),
            new Def("tense", "손에 땀을 쥐는 스릴러", null,
                    tag("mood_tense") + " and " + genre("THRILLER") + " and " + ENOUGH_VOTES, BEST),
            new Def("mystery", "추리 · 수사극", null, any("whodunit", "investigation") + " and " + ENOUGH_VOTES, BEST),
            new Def("noir", "범죄 · 누아르", null, any("noir", "organized_crime", "heist") + " and " + ENOUGH_VOTES, BEST),
            new Def("revenge", "통쾌한 복수극", null, tag("revenge") + " and " + ENOUGH_VOTES, BEST),
            new Def("light", "가볍게 보기 좋은", null, any("mood_light", "mood_funny") + " and " + ENOUGH_VOTES, BEST),
            new Def("sad", "펑펑 울고 싶을 때", null, tag("mood_sad") + " and " + ENOUGH_VOTES, BEST),
            new Def("thoughtful", "생각할 거리를 주는", null, tag("mood_thoughtful") + " and " + ENOUGH_VOTES, BEST),
            new Def("heartwarming", "마음이 따뜻해지는", null, tag("mood_heartwarming") + " and " + ENOUGH_VOTES, BEST),
            new Def("true-story", "실화 바탕", null, tag("based_true_story") + " and " + ENOUGH_VOTES, BEST),
            new Def("webtoon", "만화 · 웹툰 원작", null, tag("based_comic") + " and " + ENOUGH_VOTES, BEST),
            new Def("novel", "소설 원작", null, tag("based_novel") + " and " + ENOUGH_VOTES, BEST),
            new Def("time-slip", "타임슬립 · 회귀", null, any("time_travel", "reincarnation"), POPULAR),
            new Def("sageuk", "사극 · 궁중", null, KR + " and " + any("joseon", "royalty", "period"), BEST),
            new Def("school", "학교 · 청춘", null, any("school", "coming_of_age") + " and " + ENOUGH_VOTES, BEST),
            new Def("sports", "스포츠", null, tag("sports") + " and " + ENOUGH_VOTES, BEST),
            new Def("survival", "생존 · 디스토피아", null, any("survival", "dystopia") + " and " + ENOUGH_VOTES, BEST),
            new Def("creature", "좀비 · 크리처", null, any("zombie", "monster", "vampire") + " and " + ENOUGH_VOTES, BEST),
            new Def("space", "우주 · AI · 근미래", null, any("space_alien", "ai_robot", "future") + " and " + ENOUGH_VOTES, BEST),
            new Def("superhero", "슈퍼히어로", null, any("superhero", "superpower") + " and " + ENOUGH_VOTES, POPULAR),
            new Def("spy", "첩보 · 킬러 액션", null, any("spy", "assassin") + " and " + ENOUGH_VOTES, BEST),
            new Def("pro-drama", "의학 · 법정 드라마", null, TV + " and " + any("medical", "legal"), BEST),
            new Def("workplace", "직장 이야기", null, tag("workplace") + " and " + ENOUGH_VOTES, BEST),
            new Def("food-travel", "음식 · 여행", null, any("food", "travel") + " and " + ENOUGH_VOTES, BEST),
            new Def("music", "음악 · 뮤지컬", null, any("music_idol", "musical") + " and " + ENOUGH_VOTES, BEST),
            new Def("kids", "아이와 함께 보기", null, tag("for_kids") + " and " + ENOUGH_VOTES, BEST),
            new Def("miniseries", "짧게 끝나는 미니시리즈", null, TV + " and " + tag("miniseries") + " and " + ENOUGH_VOTES, BEST),
            new Def("retro", "80 · 90년대 감성", null, tag("era_80s_90s") + " and " + ENOUGH_VOTES, BEST),
            new Def("docu", "다큐멘터리", null, genre("DOCUMENTARY") + " and " + ENOUGH_VOTES, BEST),
            new Def("variety", "예능 · 리얼리티", null, genre("REALITY") + " and " + KR, POPULAR),
            new Def("horror", "잠 못 드는 공포", null, genre("HORROR") + " and " + ENOUGH_VOTES, BEST),
            new Def("netflix-best", "넷플릭스 평점 상위", null, provider(8) + " and " + ENOUGH_VOTES, BEST),
            new Def("disney-best", "디즈니+ 평점 상위", null, provider(337) + " and " + ENOUGH_VOTES, BEST),
            new Def("tving-best", "티빙 평점 상위", null, provider(1883) + " and " + ENOUGH_VOTES, BEST),
            new Def("wavve-best", "웨이브 평점 상위", null, provider(356) + " and " + ENOUGH_VOTES, BEST),
            new Def("watcha-best", "왓챠 평점 상위", null, provider(97) + " and " + ENOUGH_VOTES, BEST),
            new Def("coupang-best", "쿠팡플레이 평점 상위", null, provider(1881) + " and " + ENOUGH_VOTES, BEST),
            new Def("prime-best", "프라임 비디오 평점 상위", null, provider(119) + " and " + ENOUGH_VOTES, BEST),
            new Def("appletv-best", "Apple TV 평점 상위", null, provider(350) + " and " + ENOUGH_VOTES, BEST),
            // 조합 줄: 태그(LLM 태깅 포함) + 상영 시간 · 회차처럼 데이터에서 바로 계산되는 조건
            new Def("binge-weekend", "주말 하루 정주행", "8화 이하로 끝나는 시리즈",
                    TV + " and t.episode_count between 2 and 8 and not " + tag("variety") + " and " + ENOUGH_VOTES, BEST),
            new Def("short-light", "퇴근 후 가볍게", "100분 이내 가벼운 영화",
                    MOVIE + " and t.runtime_minutes between 60 and 100 and " + any("mood_light", "mood_funny", "mood_mindless")
                            + " and " + ENOUGH_VOTES, BEST),
            new Def("watch-alone", "혼자 몰입해서 보기", null, tag("watch_alone") + " and " + ENOUGH_VOTES, BEST),
            new Def("watch-family", "가족과 함께 보기", null, tag("watch_family") + " and " + FAMILY_SAFE + " and " + ENOUGH_VOTES, BEST),
            new Def("watch-date", "연인과 함께 보기", null, tag("watch_date") + " and " + ENOUGH_VOTES, BEST),
            new Def("watch-friends", "친구들과 떠들며 보기", null, tag("watch_friends") + " and " + ENOUGH_VOTES, BEST),
            new Def("cozy", "잔잔한 힐링", null, tag("mood_cozy") + " and " + ENOUGH_VOTES, BEST),
            new Def("lingering", "여운이 오래 남는", null, tag("mood_lingering") + " and " + ENOUGH_VOTES, BEST),
            new Def("chilling", "소름 돋는 반전", null, any("mood_chilling", "twist") + " and " + ENOUGH_VOTES, BEST),
            new Def("cathartic", "속이 뻥 뚫리는 사이다", null, tag("mood_cathartic") + " and " + ENOUGH_VOTES, BEST),
            new Def("bingeable", "한 번 보면 멈출 수 없는", null, TV + " and " + tag("mood_bingeable") + " and " + ENOUGH_VOTES, BEST),
            new Def("underdog", "약자의 반격 · 성장", null, tag("underdog") + " and " + ENOUGH_VOTES, BEST),
            new Def("found-family", "피는 안 섞였지만 가족", null, tag("found_family") + " and " + ENOUGH_VOTES, BEST),
            new Def("rich-poor", "빈부 · 계급 이야기", null, tag("rich_poor") + " and " + ENOUGH_VOTES, BEST),
            new Def("dating-show", "연애 예능", null, tag("dating_show"), POPULAR),
            new Def("audition", "오디션 · 경연 예능", null, any("audition", "cooking_competition"), POPULAR));

    /** 그 기간에만, 새로 나온 작품 줄 바로 아래에 고정으로 나오는 계절 · 기념일 줄 (위에 둔 것이 먼저, 한 번에 SEASONAL_MAX개까지) */
    record Seasonal(Def def, java.util.function.Predicate<LocalDate> active) {
    }

    static final int SEASONAL_MAX = 3;

    /** 월/일 기간. 해를 넘겨도 된다 (12/26 ~ 1/3) */
    static java.util.function.Predicate<LocalDate> between(int fromMonth, int fromDay, int toMonth, int toDay) {
        java.time.MonthDay from = java.time.MonthDay.of(fromMonth, fromDay);
        java.time.MonthDay to = java.time.MonthDay.of(toMonth, toDay);
        return day -> {
            java.time.MonthDay md = java.time.MonthDay.from(day);
            return from.isBefore(to) || from.equals(to) ? !md.isBefore(from) && !md.isAfter(to)
                    : !md.isBefore(from) || !md.isAfter(to);
        };
    }

    /** 음력 명절처럼 해마다 날짜가 다른 기간: [시작, 끝] 쌍 */
    static java.util.function.Predicate<LocalDate> dates(String... fromTo) {
        return day -> {
            for (int i = 0; i < fromTo.length; i += 2) {
                if (!day.isBefore(LocalDate.parse(fromTo[i])) && !day.isAfter(LocalDate.parse(fromTo[i + 1]))) {
                    return true;
                }
            }
            return false;
        };
    }

    /** 계절 줄은 누구나 편하게: 성인물 · 수위 높은 폭력은 뺀다 */
    private static final String SEASON_SAFE = "not " + any("adult", "sexual_content", "violence_heavy", "gore");

    private static final String DATE_ROMANCE = any("valentine", "watch_date", "romcom") + " and " + tag("mood_romantic")
            + " and " + ENOUGH_VOTES;
    private static final String FAMILY_TOGETHER = "(" + any("holiday_family", "watch_family") + ") and " + FAMILY_SAFE
            + " and " + ENOUGH_VOTES;

    static final List<Seasonal> SEASONAL = List.of(
            // 짧은 기념일이 먼저
            new Seasonal(new Def("valentine", "밸런타인데이, 둘이 보기 좋은 로맨스", null, DATE_ROMANCE, BEST), between(2, 7, 2, 14)),
            new Seasonal(new Def("white-day", "화이트데이, 달달한 로맨스", null, DATE_ROMANCE, BEST), between(3, 7, 3, 14)),
            new Seasonal(new Def("pepero-day", "빼빼로데이, 둘이 보기 좋은 로맨스", null, DATE_ROMANCE, BEST), between(11, 4, 11, 11)),
            new Seasonal(new Def("children-day", "어린이날, 아이와 함께", null,
                    any("for_kids", "watch_family") + " and " + FAMILY_SAFE + " and " + ENOUGH_VOTES, BEST), between(4, 28, 5, 5)),
            new Seasonal(new Def("parents-day", "어버이날, 부모님과 함께", null,
                    tag("family") + " and " + tag("mood_heartwarming") + " and " + FAMILY_SAFE + " and " + ENOUGH_VOTES, BEST),
                    between(5, 6, 5, 8)),
            // 설 · 추석: 연휴 일주일 전부터 연휴 끝까지 (음력이라 해마다 적는다. 2029년부터는 추가할 것)
            new Seasonal(new Def("seollal", "설 연휴, 온 가족이 함께", null, FAMILY_TOGETHER, BEST),
                    dates("2027-01-30", "2027-02-09", "2028-01-18", "2028-01-28")),
            new Seasonal(new Def("chuseok", "추석 연휴, 온 가족이 함께", null, FAMILY_TOGETHER, BEST),
                    dates("2026-09-17", "2026-09-27", "2027-09-07", "2027-09-17", "2028-09-25", "2028-10-05")),
            new Seasonal(new Def("halloween", "핼러윈 공포 특집", null,
                    "(" + tag("halloween") + " or (" + tag("mood_scary") + " and " + any("zombie", "vampire", "supernatural", "monster")
                            + ")) and " + ENOUGH_VOTES, BEST), between(10, 18, 10, 31)),
            new Seasonal(new Def("suneung", "수능 끝! 청춘 · 학교 이야기", null,
                    "(" + tag("exam_graduation") + " or (" + tag("school") + " and " + tag("coming_of_age") + ")) and "
                            + ENOUGH_VOTES, BEST), between(11, 12, 11, 30)),
            new Seasonal(new Def("christmas", "크리스마스에 보기 좋은", null, tag("christmas") + " and " + SEASON_SAFE, BEST), between(12, 1, 12, 25)),
            new Seasonal(new Def("new-year", "한 해를 마무리하며", "연말 · 새해 이야기와 따뜻한 작품",
                    "(" + tag("new_year") + " or (" + tag("mood_heartwarming") + " and " + tag("watch_family") + ")) and "
                            + ENOUGH_VOTES + " and " + SEASON_SAFE, BEST), between(12, 26, 1, 3)),
            // 계절
            new Seasonal(new Def("winter", "눈 내리는 겨울에", null,
                    tag("winter_snow") + " and not " + tag("military") + " and " + SEASON_SAFE, BEST), between(12, 1, 2, 28)),
            new Seasonal(new Def("spring", "봄, 설레는 첫사랑", null,
                    any("spring_blossom", "first_love") + " and " + tag("mood_romantic") + " and " + ENOUGH_VOTES + " and " + SEASON_SAFE, BEST),
                    between(3, 20, 4, 20)),
            new Seasonal(new Def("summer", "여름 · 바다 · 휴가", null, tag("summer_beach") + " and " + ENOUGH_VOTES + " and " + SEASON_SAFE, BEST),
                    between(7, 1, 8, 31)),
            new Seasonal(new Def("autumn", "가을, 여운이 남는", null, any("autumn", "mood_lingering") + " and " + ENOUGH_VOTES + " and " + SEASON_SAFE, BEST),
                    between(9, 22, 11, 10)));

    /** 모든 줄 정의 (테스트: 조건 SQL이 실제로 도는지) */
    static List<Def> allDefs() {
        List<Def> all = new ArrayList<>(FIXED);
        all.addAll(THEMES);
        SEASONAL.forEach(s -> all.add(s.def()));
        return all;
    }

    /** 그날 나올 계절 줄 (최대 SEASONAL_MAX개) */
    static List<Def> seasonalFor(LocalDate day) {
        return SEASONAL.stream().filter(s -> s.active().test(day)).map(Seasonal::def).limit(SEASONAL_MAX).toList();
    }

    private static final DateTimeFormatter PERIOD = DateTimeFormatter.ofPattern("M/d");

    private final TitleQueryRepository titles;
    private final JdbcClient jdbc;
    private final java.time.Clock clock;
    private volatile Cached cache;

    private record Cached(LocalDate day, java.time.Instant at, List<Row> rows) {
    }

    @org.springframework.beans.factory.annotation.Autowired
    public HomeRows(TitleQueryRepository titles, JdbcClient jdbc) {
        this(titles, jdbc, java.time.Clock.system(java.time.ZoneId.of("Asia/Seoul")));
    }

    HomeRows(TitleQueryRepository titles, JdbcClient jdbc, java.time.Clock clock) {
        this.titles = titles;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** 홈 줄 묶음 (offset부터 limit개). 전체 줄은 날짜별로 계산해 30분 동안 캐시한다. */
    public Page page(int offset, int limit) {
        LocalDate today = LocalDate.now(clock);
        List<Row> all = rows(today);
        int from = Math.min(offset, all.size());
        int to = Math.min(all.size(), from + limit);
        return new Page(all.subList(from, to), to < all.size(), today);
    }

    public List<Row> rows() {
        return rows(LocalDate.now(clock));
    }

    /** 캐시 비우기 (수집 잡이 끝난 뒤 등) */
    public void evict() {
        cache = null;
    }

    synchronized List<Row> rows(LocalDate today) {
        Cached c = cache;
        if (c != null && c.day().equals(today) && c.at().plus(CACHE_TTL).isAfter(clock.instant())) {
            return c.rows();
        }
        List<Row> rows = build(today);
        cache = new Cached(today, clock.instant(), rows);
        return rows;
    }

    /**
     * 넷플릭스 한국 TOP 10 → 새로 나온 작품 줄 → 그 시기의 계절 · 기념일 줄 → 넷플릭스 미국 TOP 10 → 주제 줄 DAILY_THEMES개 (날짜를 씨앗으로 섞어 매일 구성 · 순서가 바뀐다).
     * 주제 줄 안의 작품도 상위 ROW_POOL개 중 ROW_SIZE개를 날짜별로 골라, 원래 순서(평점순 등)를 유지한 채 보여 준다.
     */
    private List<Row> build(LocalDate today) {
        List<Row> rows = new ArrayList<>(netflixTop10("KR"));
        long seed = today.toEpochDay();
        for (Def d : FIXED) {
            addRow(rows, d, ROW_SIZE, seed);
        }
        for (Def d : seasonalFor(today)) {
            addRow(rows, d, ROW_POOL, seed);
        }
        rows.addAll(netflixTop10("US"));
        List<Def> themes = new ArrayList<>(THEMES);
        java.util.Collections.shuffle(themes, new java.util.Random(seed * 31 + 7));
        int before = rows.size();
        for (Def d : themes) {
            if (rows.size() - before >= DAILY_THEMES) {
                break;
            }
            addRow(rows, d, ROW_POOL, seed);
        }
        return List.copyOf(rows);
    }

    private void addRow(List<Row> rows, Def d, int fetch, long seed) {
        List<TitleCard> items = titles.cards(BASE + " and " + d.where(), d.orderBy(), Map.of(), fetch, 0);
        if (items.size() < MIN_ITEMS) {
            return;
        }
        if (items.size() > ROW_SIZE) {
            items = dailyPick(items, ROW_SIZE, seed ^ d.key().hashCode());
        }
        rows.add(new Row(d.key(), d.title(), d.subtitle(), Kind.ROW, items, null));
    }

    /** 순서를 유지한 채 n개를 고른다. 상위 1/4은 늘 남기고 나머지에서 날짜별로 무작위로 채운다. */
    static <T> List<T> dailyPick(List<T> items, int n, long seed) {
        int keep = n / 4;
        List<Integer> rest = new ArrayList<>();
        for (int i = keep; i < items.size(); i++) {
            rest.add(i);
        }
        java.util.Collections.shuffle(rest, new java.util.Random(seed));
        java.util.TreeSet<Integer> chosen = new java.util.TreeSet<>();
        for (int i = 0; i < keep; i++) {
            chosen.add(i);
        }
        chosen.addAll(rest.subList(0, Math.min(n - keep, rest.size())));
        return chosen.stream().map(items::get).toList();
    }

    /**
     * 넷플릭스 공식 나라별 주간 TOP 10 (시리즈 · 영화). 그 나라의 가장 최근 주 기준.
     * 우리 카탈로그(국내 OTT)에 없는 작품은 빠진다 — 미국 순위에는 한국에서 못 보는 작품이 섞여 있다.
     * 같은 작품의 여러 시즌이 함께 오르면(시즌 1 · 2) 높은 순위 하나로 합친다.
     */
    private List<Row> netflixTop10(String country) {
        boolean korea = country.equals("KR");
        LocalDate week = jdbc.sql("select max(week) from netflix_top10 where country = ?").param(country)
                .query(LocalDate.class).optional().orElse(null);
        if (week == null) {
            return List.of();
        }
        String period = PERIOD.format(week.minusDays(6)) + "~" + PERIOD.format(week);
        List<Row> rows = new ArrayList<>();
        for (String[] c : new String[][] { { "TV", "시리즈" }, { "FILMS", "영화" } }) {
            List<Entry> entries = jdbc.sql("""
                    select n.rank, n.show_title, n.season_title, m.title_id, m.miss_reason
                    from netflix_top10 n left join netflix_title_map m using (category, show_title)
                    where n.country = ? and n.week = ? and n.category = ? order by n.rank
                    """).params(country, week, c[0])
                    .query((rs, i) -> new Entry(rs.getInt(1), rs.getString(2), rs.getString(3), (Long) rs.getObject(4), rs.getString(5))).list();
            List<Long> ids = entries.stream().map(Entry::titleId).filter(java.util.Objects::nonNull).distinct().toList();
            Map<Long, TitleCard> cards = new HashMap<>();
            if (!ids.isEmpty()) {
                titles.cards(BASE + " and t.id in (:ids)", "t.id", Map.of("ids", ids), ids.size(), 0)
                        .forEach(t -> cards.put(t.id(), t));
            }
            List<TitleCard> items = new ArrayList<>();
            List<Integer> ranks = new ArrayList<>();
            List<Missing> missing = new ArrayList<>();
            List<Entry> shown = new ArrayList<>();
            java.util.Set<String> missingShows = new java.util.HashSet<>();
            for (Entry e : entries) {
                // 같은 작품의 다른 시즌은 높은 순위(먼저 나온 것) 하나만
                // 같은 작품의 여러 시즌이 함께 오르면 카드를 순위마다 보여 주고 시즌을 적는다 (아래 seasons)
                TitleCard card = e.titleId() == null ? null : cards.get(e.titleId());
                if (card != null) {
                    items.add(card);
                    ranks.add(e.rank());
                    shown.add(e);
                } else if (missingShows.add(e.showTitle())) {
                    boolean notInKorea = !korea && e.titleId() == null && "NOT_IN_CATALOG".equals(e.miss());
                    missing.add(new Missing(e.rank(), e.showTitle(), notInKorea ? "한국 미공개" : "정보 준비 중",
                            missReason(e.titleId() != null, e.miss(), korea)));
                }
            }
            if (items.size() < MIN_ITEMS) {
                continue;
            }
            rows.add(new Row("netflix-top10-" + (korea ? "" : "us-") + c[0].toLowerCase(),
                    (korea ? "넷플릭스 " : "미국 넷플릭스 ") + c[1] + " TOP 10",
                    korea ? "넷플릭스 공식 한국 주간 순위 · " + period : "넷플릭스 공식 미국 주간 순위 · 한국에서 볼 수 있는 작품만 · " + period,
                    Kind.TOP10, items, ranks, missing, seasonLabels(shown)));
        }
        return rows;
    }

    /** 같은 작품이 두 번 이상 오른 카드에만 시즌을 붙인다. 하나도 없으면 null */
    static List<String> seasonLabels(List<Entry> shown) {
        Map<Long, Long> count = shown.stream().collect(java.util.stream.Collectors.groupingBy(Entry::titleId, java.util.stream.Collectors.counting()));
        if (count.values().stream().allMatch(n -> n == 1)) {
            return null;
        }
        return shown.stream().map(e -> count.get(e.titleId()) > 1 ? seasonLabel(e.seasonTitle()) : null).toList();
    }

    /** "The Hunting Wives: Season 2" → "시즌 2", "…: Limited Series" → "리미티드 시리즈", "…: Part 34" → "파트 34" */
    static String seasonLabel(String seasonTitle) {
        if (seasonTitle == null || seasonTitle.isBlank() || seasonTitle.equals("N/A")) {
            return null;
        }
        String tail = seasonTitle.contains(": ") ? seasonTitle.substring(seasonTitle.lastIndexOf(": ") + 2) : seasonTitle;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)^(season|part|volume|vol\\.)\\s*(\\d+)$").matcher(tail.strip());
        if (m.find()) {
            String kind = m.group(1).toLowerCase();
            return (kind.startsWith("season") ? "시즌 " : kind.startsWith("part") ? "파트 " : "볼륨 ") + m.group(2);
        }
        if (tail.equalsIgnoreCase("Limited Series")) {
            return "리미티드 시리즈";
        }
        return tail;
    }

    /** 빈 카드에 적을 이유 */
    static String missReason(boolean linked, String miss, boolean korea) {
        if (linked) {
            return "작품 정보를 받는 중이에요";
        }
        if ("NOT_IN_CATALOG".equals(miss)) {
            return korea ? "TMDB에 아직 한국 넷플릭스 정보가 없어요" : "한국 넷플릭스에는 없는 작품이에요";
        }
        if ("NOT_ON_TMDB".equals(miss)) {
            return "TMDB에 아직 등록되지 않은 작품이에요";
        }
        return "작품을 찾는 중이에요";
    }

    private static String any(String... codes) {
        return "exists (select 1 from title_tag tt join tag on tag.id = tt.tag_id where tt.title_id = t.id "
                + "and tag.code in (" + java.util.Arrays.stream(codes).map(c -> "'" + c + "'")
                        .collect(java.util.stream.Collectors.joining(", ")) + "))";
    }

    private static String genre(String code) {
        return "exists (select 1 from title_genre g where g.title_id = t.id and g.genre_code = '" + code + "')";
    }

    private static String provider(int id) {
        return "exists (select 1 from title_provider tp where tp.title_id = t.id and tp.provider_id = " + id + ")";
    }

    private static String tag(String code) {
        return "exists (select 1 from title_tag tt join tag on tag.id = tt.tag_id where tt.title_id = t.id "
                + "and tag.code = '" + code + "')";
    }
}
