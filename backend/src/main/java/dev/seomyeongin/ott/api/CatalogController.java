package dev.seomyeongin.ott.api;

import java.util.List;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.seomyeongin.ott.api.TitleQueryRepository.Page;
import dev.seomyeongin.ott.api.TitleQueryRepository.TitleCard;
import dev.seomyeongin.ott.domain.Provider;
import dev.seomyeongin.ott.domain.ProviderRepository;
import dev.seomyeongin.ott.domain.TitleType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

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

    @GetMapping("/titles")
    public Page<TitleCard> titles(
            @RequestParam(required = false) TitleType type,
            @RequestParam(required = false) Integer provider,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "40") @Min(1) @Max(100) int size) {
        return titles.search(type, provider, page, size);
    }
}
