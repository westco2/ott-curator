package dev.seomyeongin.ott.batch;

import java.util.Set;

import org.springframework.batch.infrastructure.item.ItemProcessor;

import dev.seomyeongin.ott.source.imdb.ImdbRating;

/** 우리 DB에 있는 imdb_id만 통과시킨다. 나머지 수백만 건은 null을 돌려 걸러낸다 (filterCount로 집계됨). */
public class KnownImdbIdFilter implements ItemProcessor<ImdbRating, ImdbRating> {

    private final Set<String> known;

    public KnownImdbIdFilter(Set<String> known) {
        this.known = known;
    }

    @Override
    public ImdbRating process(ImdbRating rating) {
        return known.contains(rating.imdbId()) ? rating : null;
    }

    public int size() {
        return known.size();
    }
}
