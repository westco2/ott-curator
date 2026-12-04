package dev.seomyeongin.ott.source.imdb;

/** title.episode.tsv.gz 한 줄. 시즌 · 회차 번호가 없는(\N) 에피소드도 있다. */
public record ImdbEpisode(String tconst, String parentTconst, Integer seasonNumber, Integer episodeNumber) {
}
