package dev.seomyeongin.ott.normalize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

import dev.seomyeongin.ott.normalize.TagDictionary.TagDef;

class TagDictionaryTest {

    @Test
    void 실제_사전_파일이_형식에_맞는다() {
        List<TagDef> tags = TagDictionary.load(new ClassPathResource("normalize/tags.tsv"));

        assertThat(tags).hasSizeGreaterThan(100);
        assertThat(tags).allSatisfy(t -> {
            assertThat(t.terms()).isNotEmpty();
            assertThat(t.terms()).allSatisfy(term -> assertThat(term).isEqualTo(TagDictionary.normalizeTerm(term)));
        });
        assertThat(tags).filteredOn(t -> t.code().equals("twist")).singleElement()
                .satisfies(t -> assertThat(t.terms()).contains("plot twist"));
    }

    @Test
    void 열_개수_분류_중복_code를_검사한다() {
        assertThatThrownBy(() -> load("a\t이름\tTHEME"))
                .hasMessageContaining("열이 4개");
        assertThatThrownBy(() -> load("a\t이름\tUNKNOWN\tx"))
                .hasMessageContaining("분류");
        assertThatThrownBy(() -> load("a\t이름\tTHEME\tx\na\t이름2\tMOOD\ty"))
                .hasMessageContaining("중복");
    }

    @Test
    void 동의어를_정규화한다() {
        List<TagDef> tags = load("# 주석\n\ntwist\t반전\tTHEME\t Plot  Twist |twist ending||");
        assertThat(tags.getFirst().terms()).containsExactly("plot twist", "twist ending");
    }

    private static List<TagDef> load(String content) {
        return TagDictionary.load(new ByteArrayResource(content.getBytes(StandardCharsets.UTF_8)));
    }
}
