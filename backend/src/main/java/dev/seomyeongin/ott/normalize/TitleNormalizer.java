package dev.seomyeongin.ott.normalize;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 검색 · 매칭용 제목 정규화.
 * <ul>
 *   <li>{@link #normalize}: 전각/반각 통일(NFKC) → 소문자 → 괄호 안 부제 제거 → 글자 · 숫자만 남김</li>
 *   <li>{@link #choseong}: 한글 음절은 초성으로, 영문 · 숫자는 그대로 ("기생충" → "ㄱㅅㅊ")</li>
 * </ul>
 */
public final class TitleNormalizer {

    private static final Pattern BRACKETS = Pattern.compile("[(\\[{（【][^)\\]}）】]*[)\\]}）】]");
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]");
    private static final char[] CHOSEONG = {
            'ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ', 'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ' };
    private static final int HANGUL_START = 0xAC00;
    private static final int HANGUL_END = 0xD7A3;
    private static final int SYLLABLES_PER_INITIAL = 21 * 28;

    private TitleNormalizer() {
    }

    public static String normalize(String title) {
        if (title == null) {
            return null;
        }
        String s = Normalizer.normalize(title, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        String withoutBrackets = BRACKETS.matcher(s).replaceAll(" ");
        // 괄호가 제목 전부였다면("(500) Days of Summer"류는 괄호 밖이 남음) 원문을 쓴다
        String base = NON_WORD.matcher(withoutBrackets).replaceAll("").isEmpty() ? s : withoutBrackets;
        String result = NON_WORD.matcher(base).replaceAll("");
        return result.isEmpty() ? null : result;
    }

    public static String choseong(String title) {
        String n = normalize(title);
        if (n == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(n.length());
        n.codePoints().forEach(cp -> {
            if (cp >= HANGUL_START && cp <= HANGUL_END) {
                sb.append(CHOSEONG[(cp - HANGUL_START) / SYLLABLES_PER_INITIAL]);
            } else {
                sb.appendCodePoint(cp);
            }
        });
        return sb.toString();
    }

    /** 글자 2-gram Dice 계수 (0~1). 한글은 음절 단위라 짧은 제목에서도 잘 동작한다. */
    public static double similarity(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        if (a.equals(b)) {
            return 1;
        }
        if (a.codePointCount(0, a.length()) < 2 || b.codePointCount(0, b.length()) < 2) {
            return 0;
        }
        java.util.Map<String, Integer> bigrams = new java.util.HashMap<>();
        int[] ca = a.codePoints().toArray();
        for (int i = 0; i < ca.length - 1; i++) {
            bigrams.merge(new String(ca, i, 2), 1, Integer::sum);
        }
        int[] cb = b.codePoints().toArray();
        int overlap = 0;
        for (int i = 0; i < cb.length - 1; i++) {
            String bg = new String(cb, i, 2);
            Integer count = bigrams.get(bg);
            if (count != null && count > 0) {
                overlap++;
                bigrams.put(bg, count - 1);
            }
        }
        return 2.0 * overlap / ((ca.length - 1) + (cb.length - 1));
    }
}
