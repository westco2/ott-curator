package dev.seomyeongin.ott.batch;

import java.util.Set;

import org.springframework.batch.infrastructure.item.ItemProcessor;

import dev.seomyeongin.ott.source.imdb.ImdbEpisode;

/** 우리 드라마의 에피소드이면서 시즌 번호가 있는 것만 통과시킨다 (약 900만 줄 중 일부). */
public class KnownSeriesEpisodeFilter implements ItemProcessor<ImdbEpisode, ImdbEpisode> {

    private final Set<String> series;

    public KnownSeriesEpisodeFilter(Set<String> series) {
        this.series = series;
    }

    @Override
    public ImdbEpisode process(ImdbEpisode e) {
        return e.seasonNumber() != null && series.contains(e.parentTconst()) ? e : null;
    }
}
