package dev.seomyeongin.ott.batch;

import dev.seomyeongin.ott.domain.TitleType;

/** 상세를 가져올 작품 (배치 reader 항목) */
public record TitleRef(long id, TitleType type, int tmdbId) {
}
