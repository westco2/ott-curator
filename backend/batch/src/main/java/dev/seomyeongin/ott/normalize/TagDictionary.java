package dev.seomyeongin.ott.normalize;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.core.io.Resource;

/** resources/normalize/tags.tsv (code, 한글 이름, 분류, 동의어|...)를 읽는다. */
public final class TagDictionary {

    public static final Set<String> CATEGORIES = Set.of("SOURCE", "FORMAT", "THEME", "SETTING", "MOOD", "STYLE",
            "OCCASION", "AUDIENCE", "CAUTION");

    public record TagDef(String code, String nameKo, String category, Set<String> terms) {
    }

    private TagDictionary() {
    }

    public static List<TagDef> load(Resource resource) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            List<TagDef> tags = new ArrayList<>();
            Set<String> codes = new HashSet<>();
            String line;
            int lineNo = 0;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] cols = line.split("\t", -1);
                if (cols.length != 4) {
                    throw new IllegalArgumentException("tags.tsv " + lineNo + "번째 줄: 열이 4개가 아님");
                }
                String code = cols[0].trim();
                String category = cols[2].trim();
                if (!CATEGORIES.contains(category)) {
                    throw new IllegalArgumentException("tags.tsv " + lineNo + "번째 줄: 알 수 없는 분류 " + category);
                }
                if (!codes.add(code)) {
                    throw new IllegalArgumentException("tags.tsv " + lineNo + "번째 줄: 중복 code " + code);
                }
                Set<String> terms = new LinkedHashSet<>();
                Arrays.stream(cols[3].split("\\|")).map(TagDictionary::normalizeTerm)
                        .filter(t -> !t.isEmpty()).forEach(terms::add);
                tags.add(new TagDef(code, cols[1].trim(), category, terms));
            }
            return tags;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** DB의 lower(trim(name))과 같은 결과가 되도록: NFKC + 소문자 + 공백 정리 */
    public static String normalizeTerm(String term) {
        return Normalizer.normalize(term, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
    }
}
