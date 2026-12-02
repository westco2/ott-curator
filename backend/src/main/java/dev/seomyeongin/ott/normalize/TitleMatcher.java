package dev.seomyeongin.ott.normalize;

import java.util.Set;

import dev.seomyeongin.ott.domain.TitleType;

/**
 * 외부 소스(ID 체계가 다른 왓챠피디아 등)의 작품이 우리 작품과 같은지 0~1 신뢰도로 판정한다.
 * 정보가 없는 항목(감독을 모르는 경우 등)은 빼고 나머지 가중치로 다시 나눈다.
 */
public final class TitleMatcher {

    /** 이 이상이면 자동 연결, 미만이면 사람이 확인 (설계 4-1) */
    public static final double AUTO_MATCH_THRESHOLD = 0.9;

    static final double W_TITLE = 0.55;
    static final double W_YEAR = 0.20;
    static final double W_DIRECTOR = 0.15;
    static final double W_TYPE = 0.10;

    private TitleMatcher() {
    }

    public record External(String title, String originalTitle, Integer year, TitleType type, Set<String> directors) {
    }

    public record Candidate(long titleId, String normTitle, String normOriginal, Integer year, TitleType type,
            Set<String> directors) {
    }

    public static double score(External ext, Candidate cand) {
        String extTitle = TitleNormalizer.normalize(ext.title());
        String extOriginal = TitleNormalizer.normalize(ext.originalTitle());
        double titleSim = max(
                TitleNormalizer.similarity(extTitle, cand.normTitle()),
                TitleNormalizer.similarity(extTitle, cand.normOriginal()),
                TitleNormalizer.similarity(extOriginal, cand.normOriginal()),
                TitleNormalizer.similarity(extOriginal, cand.normTitle()));

        double weighted = W_TITLE * titleSim;
        double weights = W_TITLE;

        if (ext.year() != null && cand.year() != null) {
            int diff = Math.abs(ext.year() - cand.year());
            weighted += W_YEAR * (diff == 0 ? 1.0 : diff == 1 ? 0.7 : 0.0);   // 개봉 국가별 연도 차이 허용
            weights += W_YEAR;
        }
        if (notEmpty(ext.directors()) && notEmpty(cand.directors())) {
            Set<String> a = normalizeNames(ext.directors());
            boolean shared = normalizeNames(cand.directors()).stream().anyMatch(a::contains);
            weighted += W_DIRECTOR * (shared ? 1.0 : 0.0);
            weights += W_DIRECTOR;
        }
        if (ext.type() != null && cand.type() != null) {
            weighted += W_TYPE * (ext.type() == cand.type() ? 1.0 : 0.0);
            weights += W_TYPE;
        }
        double score = weighted / weights;
        // 제목이 거의 다르면 다른 항목이 다 맞아도 자동 연결 못 하게
        return titleSim < 0.5 ? Math.min(score, 0.5) : score;
    }

    private static Set<String> normalizeNames(Set<String> names) {
        return names.stream().map(TitleNormalizer::normalize).filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
    }

    private static boolean notEmpty(Set<String> s) {
        return s != null && !s.isEmpty();
    }

    private static double max(double... values) {
        double m = 0;
        for (double v : values) {
            m = Math.max(m, v);
        }
        return m;
    }
}
