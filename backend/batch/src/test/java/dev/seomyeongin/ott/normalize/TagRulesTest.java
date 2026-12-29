package dev.seomyeongin.ott.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import dev.seomyeongin.ott.normalize.TagDictionary.TagDef;

/** 규칙이 실제로 지우는 것은 NormalizeJobIntegrationTest에서 본다 */
class TagRulesTest {

    @Test
    void 규칙에_쓰는_태그가_모두_사전에_있다() {
        // 사전에서 태그 이름을 바꾸면 규칙이 조용히 아무 일도 하지 않게 된다
        List<String> used = Pattern.compile("(?:tag|y)\\.code in \\(([^)]*)\\)").matcher(TagRules.sql()).results()
                .flatMap(m -> Arrays.stream(m.group(1).replace("'", "").split(", "))).distinct().toList();

        assertThat(used).contains("romcom", "mood_romantic");
        assertThat(TagDictionary.load(new ClassPathResource("normalize/tags.tsv"))).extracting(TagDef::code).containsAll(used);
    }
}
