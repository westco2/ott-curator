package dev.seomyeongin.ott.source.imdb;

/** IMDb title.ratings.tsv 한 줄: tconst, averageRating, numVotes */
public record ImdbRating(String imdbId, double averageRating, int numVotes) {
}
