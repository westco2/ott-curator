package dev.seomyeongin.ott.batch;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/** 설정의 OTT 이름과 TMDB provider 이름을 공백 · 대소문자 · 기호 무시하고 비교한다. */
public final class ProviderNameMatcher {

    private final List<String> wanted;

    public ProviderNameMatcher(List<String> names) {
        this.wanted = names.stream().map(ProviderNameMatcher::normalize).toList();
    }

    public boolean matches(String providerName) {
        // 완전 일치만 허용: "Netflix"가 "Netflix basic with Ads"까지 잡지 않도록
        return wanted.contains(normalize(providerName));
    }

    static String normalize(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
