package dev.seomyeongin.ott.batch;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.seomyeongin.ott.config.OttProperties;
import dev.seomyeongin.ott.domain.TitleType;
import dev.seomyeongin.ott.source.tmdb.TmdbClient;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.DiscoverItem;
import dev.seomyeongin.ott.source.tmdb.TmdbModels.DiscoverPage;

/**
 * 수집 대상 OTT × (영화, 드라마)의 작품 목록을 한 번 호출에 한 페이지씩 받아 등록한다.
 * 페이지마다 커밋하고 진행 위치(대상 순번, 페이지)를 step ExecutionContext에 저장하므로,
 * 중간에 실패해도 재시작하면 그 페이지부터 이어서 진행한다.
 */
class TmdbDiscoverTasklet implements Tasklet {

    private static final Logger log = LoggerFactory.getLogger(TmdbDiscoverTasklet.class);
    private static final String TARGET_INDEX = "discover.targetIndex";
    private static final String PAGE = "discover.page";

    private final TmdbClient tmdb;
    private final JdbcTemplate jdbc;
    private final int maxPages;

    TmdbDiscoverTasklet(TmdbClient tmdb, JdbcTemplate jdbc, OttProperties props) {
        this.tmdb = tmdb;
        this.jdbc = jdbc;
        this.maxPages = props.tmdb().maxPagesPerQuery();
    }

    private record Target(int providerId, TitleType type) {
    }

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        ExecutionContext ctx = chunkContext.getStepContext().getStepExecution().getExecutionContext();
        List<Target> targets = targets();
        int index = ctx.getInt(TARGET_INDEX, 0);
        int page = ctx.getInt(PAGE, 1);
        if (index >= targets.size()) {
            return RepeatStatus.FINISHED;
        }

        Target target = targets.get(index);
        if (page == 1) {
            jdbc.update("""
                    insert into discover_run (provider_id, type, started_at) values (?, ?, now())
                    on conflict (provider_id, type) do update set started_at = now(), finished_at = null, complete = false
                    """, target.providerId(), target.type().name());
        }
        DiscoverPage result = tmdb.discover(target.type(), target.providerId(), page);
        upsertStubs(target.type(), result.results());
        markSeen(target, result.results());
        contribution.incrementReadCount();
        contribution.incrementWriteCount(result.results().size());

        int lastPage = Math.min(result.totalPages(), maxPages);
        if (page >= lastPage) {
            if (result.totalPages() > maxPages) {
                log.warn("provider {} {}: 결과 {}건 중 {}페이지까지만 수집됨 (TMDB 한도). 연도별 분할 수집이 필요합니다.",
                        target.providerId(), target.type(), result.totalResults(), maxPages);
            }
            log.info("provider {} {} 완료: {}페이지, {}건", target.providerId(), target.type(), lastPage,
                    result.totalResults());
            jdbc.update("update discover_run set finished_at = now(), complete = ? where provider_id = ? and type = ?",
                    result.totalPages() <= maxPages, target.providerId(), target.type().name());
            ctx.putInt(TARGET_INDEX, index + 1);
            ctx.putInt(PAGE, 1);
        } else {
            ctx.putInt(PAGE, page + 1);
        }
        return index + 1 >= targets.size() && page >= lastPage ? RepeatStatus.FINISHED : RepeatStatus.CONTINUABLE;
    }

    private List<Target> targets() {
        return jdbc.queryForList("select id from provider where enabled order by id", Integer.class).stream()
                .flatMap(id -> java.util.Arrays.stream(TitleType.values()).map(t -> new Target(id, t)))
                .toList();
    }

    /** 이 OTT 목록에서 본 작품 (저장된 OTT 정보와 비교해 바뀐 작품을 찾는 데 쓴다) */
    private void markSeen(Target target, List<DiscoverItem> items) {
        jdbc.batchUpdate("""
                insert into discover_seen (title_id, provider_id, seen_at)
                select id, ?, now() from title where type = ? and tmdb_id = ?
                on conflict (title_id, provider_id) do update set seen_at = now()
                """, items, items.size(), (ps, it) -> {
                    ps.setInt(1, target.providerId());
                    ps.setString(2, target.type().name());
                    ps.setInt(3, it.id());
                });
    }

    private void upsertStubs(TitleType type, List<DiscoverItem> items) {
        jdbc.batchUpdate("""
                insert into title (type, tmdb_id, title_ko, poster_path, tmdb_popularity) values (?, ?, ?, ?, ?)
                on conflict (type, tmdb_id) do update set tmdb_popularity = excluded.tmdb_popularity,
                    title_ko = coalesce(title.title_ko, excluded.title_ko),
                    poster_path = coalesce(title.poster_path, excluded.poster_path)
                """, items, items.size(), (ps, it) -> {
                    ps.setString(1, type.name());
                    ps.setInt(2, it.id());
                    ps.setString(3, it.displayTitle());
                    ps.setString(4, it.posterPath());
                    ps.setDouble(5, it.popularity());
                });
    }
}
