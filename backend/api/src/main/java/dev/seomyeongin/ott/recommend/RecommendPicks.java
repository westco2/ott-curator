package dev.seomyeongin.ott.recommend;

import java.util.List;

/** 후보 중에서 고른 작품과 이유 */
public record RecommendPicks(String reply, List<Pick> picks) {

    public record Pick(long id, String reason) {
    }
}
