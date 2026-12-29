package dev.seomyeongin.ott.api;

import java.util.List;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.seomyeongin.ott.api.TitleQueryRepository.GenreCount;
import dev.seomyeongin.ott.api.TitleQueryRepository.Page;
import dev.seomyeongin.ott.api.TitleQueryRepository.Sort;
import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;
import dev.seomyeongin.ott.domain.Provider;
import dev.seomyeongin.ott.domain.ProviderRepository;
import dev.seomyeongin.ott.domain.TitleType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

@RestController
@RequestMapping("/api")
@Validated
public class CatalogController {

    private final ProviderRepository providers;
    private final TitleQueryRepository titles;
    private final TitleDetailQuery details;
    private final HomeRows home;
    private final ShowcaseQuery showcase;
    private final dev.seomyeongin.ott.auth.CurrentUser currentUser;

    public CatalogController(ProviderRepository providers, TitleQueryRepository titles, TitleDetailQuery details,
            HomeRows home, ShowcaseQuery showcase, dev.seomyeongin.ott.auth.CurrentUser currentUser) {
        this.currentUser = currentUser;
        this.showcase = showcase;
        this.providers = providers;
        this.titles = titles;
        this.details = details;
        this.home = home;
    }

    /** 홈 화면의 가로 줄들 (넷플릭스 TOP 10, 새로 나온 작품, 매일 바뀌는 주제 줄). 스크롤하면 offset을 늘려 이어서 받는다. */
    @GetMapping("/home")
    public HomeRows.Page home(@RequestParam(defaultValue = "0") @Min(0) @Max(200) int offset,
            @RequestParam(defaultValue = "6") @Min(1) @Max(50) int limit) {
        return home.page(offset, limit);
    }

    /** 홈 맨 위 대표 작품 (큰 배경 이미지) */
    @GetMapping("/featured")
    public List<ShowcaseQuery.Featured> featured() {
        return showcase.featured(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul")));
    }

    /** 비슷한 작품 (감독 · 작가 · 태그 · 장르 겹침 + 품질) */
    @GetMapping("/titles/{id}/similar")
    public List<TitleCard> similar(@PathVariable long id) {
        if (!details.exists(id)) {
            throw new NotFoundException("없는 작품: " + id);
        }
        return showcase.similar(id, 20, currentUser.idOrAnonymous());
    }

    /** 제목 검색 (한글 제목 · 원제 · 영어 제목 · 초성). 자동완성은 limit을 작게 */
    @GetMapping("/search")
    public List<TitleCard> search(@RequestParam @jakarta.validation.constraints.Size(min = 1, max = 100) String q,
            @RequestParam(defaultValue = "40") @Min(1) @Max(100) int limit) {
        return titles.searchByTitle(q, limit);
    }

    @GetMapping("/titles/{id}")
    public TitleDetailQuery.TitleView title(@PathVariable long id) {
        return details.find(id, currentUser.idOrAnonymous()).orElseThrow(() -> new NotFoundException("없는 작품: " + id));
    }

    /** 드라마 시즌별 평점 (TMDB 시즌 점수 + IMDb 에피소드 평균). 두 소스의 시즌 번호가 다를 수 있다. */
    @GetMapping("/titles/{id}/seasons")
    public List<TitleDetailQuery.SeasonView> seasons(@PathVariable long id) {
        if (!details.exists(id)) {
            throw new NotFoundException("없는 작품: " + id);
        }
        return details.seasons(id);
    }

    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NOT_FOUND)
    static class NotFoundException extends RuntimeException {
        NotFoundException(String message) {
            super(message);
        }
    }

    public record ProviderView(int id, String name, String logoPath) {
        static ProviderView of(Provider p) {
            return new ProviderView(p.getId(), p.getName(), p.getLogoPath());
        }
    }

    /** 수집 대상 OTT */
    @GetMapping("/providers")
    public List<ProviderView> providers() {
        return providers.findByEnabledTrueOrderByDisplayPriorityAsc().stream().map(ProviderView::of).toList();
    }

    /** 공통 장르와 작품 수 */
    @GetMapping("/genres")
    public List<GenreCount> genres() {
        return titles.genres();
    }

    @GetMapping("/titles")
    public Page<TitleCard> titles(
            @RequestParam(required = false) TitleType type,
            @RequestParam(required = false) Integer provider,
            @RequestParam(required = false) @Pattern(regexp = "[A-Z]{2,20}") String genre,
            @RequestParam(defaultValue = "POPULAR") Sort sort,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "40") @Min(1) @Max(100) int size) {
        return titles.search(type, provider, genre, sort, page, size);
    }
}
