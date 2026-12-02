package dev.seomyeongin.ott.source.wikidata;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 위키데이터 상 이름(영어)으로 주요 시상식을 가려낸다. 목록에 없는 시상식(비평가 협회상 등)은 null.
 * 상 이름 또는 상위 항목(part of) 이름 중 하나만 맞으면 된다.
 */
public final class AwardCeremonies {

    private record Rule(String ceremony, Pattern pattern) {
    }

    private static final Pattern EXCLUDE = Pattern.compile("(?i)submission|japan academy|asian academy|academy of");

    /** 순서가 우선순위 (화면에서도 이 순서로 보여준다) */
    private static final List<Rule> RULES = List.of(
            new Rule("아카데미상", Pattern.compile("(?i)^academy awards?\\b")),
            new Rule("칸 영화제", Pattern.compile("(?i)palme d'or|cannes")),
            new Rule("베니스 영화제", Pattern.compile("(?i)golden lion|venice")),
            new Rule("베를린 영화제", Pattern.compile("(?i)golden bear|silver bear|berlin")),
            new Rule("골든글로브", Pattern.compile("(?i)golden globe")),
            new Rule("에미상", Pattern.compile("(?i)primetime emmy|international emmy")),
            new Rule("영국 아카데미(BAFTA)", Pattern.compile("(?i)bafta|british academy")),
            new Rule("백상예술대상", Pattern.compile("(?i)baeksang")),
            new Rule("청룡상", Pattern.compile("(?i)blue dragon")),
            new Rule("대종상", Pattern.compile("(?i)grand bell")));

    public static final List<String> ORDER = RULES.stream().map(Rule::ceremony).toList();

    private AwardCeremonies() {
    }

    public static String classify(String awardEn, String parentEn) {
        for (String label : new String[] { awardEn, parentEn }) {
            if (label == null || label.isBlank() || EXCLUDE.matcher(label).find()) {
                continue;
            }
            for (Rule r : RULES) {
                if (r.pattern().matcher(label).find()) {
                    return r.ceremony();
                }
            }
        }
        return null;
    }
}
