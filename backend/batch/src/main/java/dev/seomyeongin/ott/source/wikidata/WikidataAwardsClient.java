package dev.seomyeongin.ott.source.wikidata;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 위키데이터 SPARQL로 IMDb ID별 수상(P166) · 후보(P1411) 기록을 가져온다. 위키데이터 데이터는 CC0.
 * 공용 서비스라 한 번에 한 요청만 보내고, 요청 사이에 쉰다(호출하는 쪽에서).
 */
@Component
public class WikidataAwardsClient {

    public record Award(String imdbId, String awardQid, String result, int year, String nameEn, String nameKo,
            String ceremony) {
    }

    private static final String QUERY = """
            SELECT ?imdb ?kind ?award ?awardEn ?awardKo ?parentEn ?time ?ctime WHERE {
              VALUES ?imdb { %s }
              ?item wdt:P345 ?imdb .
              { ?item p:P166 ?st . ?st ps:P166 ?award . BIND("WON" AS ?kind) }
              UNION { ?item p:P1411 ?st . ?st ps:P1411 ?award . BIND("NOMINATED" AS ?kind) }
              OPTIONAL { ?st pq:P585 ?time }
              OPTIONAL { ?st pq:P805 ?cer . ?cer wdt:P585 ?ctime }
              OPTIONAL { ?award wdt:P361 ?parent . ?parent rdfs:label ?parentEn FILTER(lang(?parentEn) = "en") }
              OPTIONAL { ?award rdfs:label ?awardEn FILTER(lang(?awardEn) = "en") }
              OPTIONAL { ?award rdfs:label ?awardKo FILTER(lang(?awardKo) = "ko") }
            }""";

    private final String endpoint;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();

    public WikidataAwardsClient(@Value("${ott.wikidata.sparql-url:https://query.wikidata.org/sparql}") String endpoint) {
        this.endpoint = endpoint;
    }

    public List<Award> fetch(List<String> imdbIds) throws IOException, InterruptedException {
        String values = imdbIds.stream().filter(id -> id.matches("tt\\d+")).map(id -> "\"" + id + "\"")
                .collect(Collectors.joining(" "));
        if (values.isEmpty()) {
            return List.of();
        }
        String body = "query=" + URLEncoder.encode(QUERY.formatted(values), StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofSeconds(90))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/sparql-results+json")
                .header("User-Agent", "ott-curator/0.1 (personal non-commercial project)")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("위키데이터 SPARQL 실패: HTTP " + response.statusCode());
        }
        return parse(response.body());
    }

    /** 같은 작품 · 상 · 결과 · 연도는 하나로 (상위 항목이 여러 개면 줄이 늘어나므로) */
    List<Award> parse(String body) {
        Map<String, Award> unique = new LinkedHashMap<>();
        for (JsonNode b : json.readTree(body).path("results").path("bindings")) {
            String qid = text(b, "award");
            if (qid == null) {
                continue;
            }
            qid = qid.substring(qid.lastIndexOf('/') + 1);
            String imdb = text(b, "imdb");
            String result = text(b, "kind");
            int year = year(text(b, "ctime"), text(b, "time"));
            String nameEn = text(b, "awardEn");
            String ceremony = AwardCeremonies.classify(nameEn, text(b, "parentEn"));
            String key = imdb + "|" + qid + "|" + result + "|" + year;
            Award prev = unique.get(key);
            if (prev == null || (prev.ceremony() == null && ceremony != null)) {
                unique.put(key, new Award(imdb, qid, result, year, nameEn, text(b, "awardKo"), ceremony));
            }
        }
        return new ArrayList<>(unique.values());
    }

    /** 시상식 날짜(P805→P585)가 수상 시점(P585)보다 정확하다. 없으면 0 */
    private static int year(String... times) {
        for (String t : times) {
            if (t != null && t.length() >= 4 && t.substring(0, 4).chars().allMatch(Character::isDigit)) {
                return Integer.parseInt(t.substring(0, 4));
            }
        }
        return 0;
    }

    private static String text(JsonNode binding, String name) {
        JsonNode v = binding.path(name).path("value");
        return v.isMissingNode() || v.isNull() ? null : v.asText();
    }
}
