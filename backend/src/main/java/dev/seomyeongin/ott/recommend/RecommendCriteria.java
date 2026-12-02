package dev.seomyeongin.ott.recommend;

import java.util.List;

/**
 * 대화에서 뽑아낸 추천 조건. 모델이 JSON Schema(코드 목록을 enum으로 제한)에 맞춰 채운다.
 * 값이 없으면 빈 목록 / 0 / "ANY".
 */
public record RecommendCriteria(
        String type,               // MOVIE | TV | ANY
        List<String> genres,       // genre.code
        List<String> tags,         // tag.code
        List<String> countries,    // ISO 3166-1 alpha-2 (KR, US, JP …)
        List<Integer> providers,   // provider.id
        int yearFrom,
        int yearTo,
        List<String> similarTo,    // "인터스텔라 같은" → 제목
        List<String> keywords,     // 줄거리에서 찾을 한국어 낱말 (최대 5)
        String summary) {          // 조건을 한 줄로 (화면에 보여줌)

    public RecommendCriteria {
        type = type == null ? "ANY" : type;
        genres = genres == null ? List.of() : genres;
        tags = tags == null ? List.of() : tags;
        countries = countries == null ? List.of() : countries;
        providers = providers == null ? List.of() : providers;
        similarTo = similarTo == null ? List.of() : similarTo;
        keywords = keywords == null ? List.of() : keywords.stream().filter(k -> k != null && k.strip().length() >= 2)
                .map(String::strip).limit(5).toList();
    }
}
