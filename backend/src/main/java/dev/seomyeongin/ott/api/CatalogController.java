package dev.seomyeongin.ott.api;

import java.util.List;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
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

    public CatalogController(ProviderRepository providers, TitleQueryRepository titles) {
        this.providers = providers;
        this.titles = titles;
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
