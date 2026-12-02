package dev.seomyeongin.ott.source.netflix;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 넷플릭스가 공개하는 국가별 주간 TOP 10 (top10.netflix.com의 all-weeks-countries.tsv, 약 25MB).
 * 파일이 커서 받은 지 12시간 안이면 다시 받지 않고 저장해 둔 파일을 읽는다 (넷플릭스는 주 1회 갱신).
 * 한 줄씩 읽어 해당 국가의 최근 몇 주만 남긴다.
 */
@Component
public class NetflixTop10Client {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(NetflixTop10Client.class);

    public record Entry(LocalDate week, String category, int rank, String showTitle, String seasonTitle,
            Integer weeksInTop10) {
    }

    static final Duration FRESH_FOR = Duration.ofHours(12);

    private final String url;
    private final Path file;
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    public NetflixTop10Client(
            @Value("${ott.netflix.top10-url:https://www.netflix.com/tudum/top10/data/all-weeks-countries.tsv}") String url,
            @Value("${ott.imdb.data-dir:data}") Path dataDir) {
        this.url = url;
        this.file = dataDir.resolve("netflix/all-weeks-countries.tsv");
    }

    /** 받기에 실패해도(넷플릭스 서버 연결이 간헐적으로 끊김) 전에 받아 둔 파일이 있으면 그걸로 진행한다 */
    public List<Entry> fetch(String countryIso2, int weeks) throws IOException, InterruptedException {
        try {
            downloadWithRetry();
        } catch (IOException e) {
            if (!Files.exists(file)) {
                throw e;
            }
            log.warn("넷플릭스 TOP 10 다운로드 실패, 저장해 둔 파일 사용: {}", e.toString());
        }
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return parse(reader, countryIso2, weeks);
        }
    }

    private void downloadWithRetry() throws IOException, InterruptedException {
        for (int attempt = 1; ; attempt++) {
            try {
                download();
                return;
            } catch (IOException e) {
                if (attempt >= 3) {
                    throw e;
                }
                log.warn("넷플릭스 TOP 10 다운로드 재시도 {}/3: {}", attempt, e.toString());
                Thread.sleep(Duration.ofSeconds(20L * attempt));
            }
        }
    }

    private void download() throws IOException, InterruptedException {
        if (Files.exists(file) && Files.getLastModifiedTime(file).toInstant().isAfter(Instant.now().minus(FRESH_FOR))) {
            return;
        }
        Files.createDirectories(file.getParent());
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(3))
                .header("User-Agent", "ott-curator/0.1 (personal, non-commercial)").GET().build();
        HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) {
            throw new IOException("넷플릭스 TOP 10 다운로드 실패: HTTP " + response.statusCode());
        }
        Path tmp = file.resolveSibling(file.getFileName() + ".part");
        try (InputStream in = response.body()) {
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** 열: country_name, country_iso2, week, category(Films|TV), weekly_rank, show_title, season_title, cumulative_weeks_in_top_10 */
    static List<Entry> parse(BufferedReader reader, String countryIso2, int weeks) throws IOException {
        List<Entry> all = new ArrayList<>();
        String header = reader.readLine();
        if (header == null || !header.startsWith("country_name\tcountry_iso2\tweek\tcategory\tweekly_rank\tshow_title")) {
            throw new IOException("넷플릭스 TOP 10 파일 형식이 바뀌었습니다: " + header);
        }
        String line;
        while ((line = reader.readLine()) != null) {
            String[] f = line.split("\t", -1);
            if (f.length < 8 || !countryIso2.equals(f[1])) {
                continue;
            }
            String category = switch (f[3]) {
                case "Films" -> "FILMS";
                case "TV" -> "TV";
                default -> null;
            };
            if (category == null) {
                continue;
            }
            all.add(new Entry(LocalDate.parse(f[2]), category, Integer.parseInt(f[4]), f[5].strip(),
                    blankToNull(f[6]), f[7].isBlank() ? null : Integer.parseInt(f[7])));
        }
        TreeSet<LocalDate> recent = new TreeSet<>(Comparator.reverseOrder());
        all.forEach(e -> recent.add(e.week()));
        Set<LocalDate> keep = new TreeSet<>(recent.stream().limit(weeks).toList());
        return all.stream().filter(e -> keep.contains(e.week())).toList();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() || s.equals("N/A") ? null : s.strip();
    }
}
