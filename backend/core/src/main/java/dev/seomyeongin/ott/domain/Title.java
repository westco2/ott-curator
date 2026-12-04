package dev.seomyeongin.ott.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 작품 (영화 · 드라마 시리즈). 수집 쓰기는 배치의 JDBC upsert가 맡고, 엔티티는 조회용이다. */
@Entity
@Table(name = "title")
public class Title {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    private TitleType type;

    private Integer tmdbId;
    private String imdbId;
    private String titleKo;
    private String originalTitle;
    private String originalLanguage;
    private String overview;
    private LocalDate releaseDate;
    private Integer runtimeMinutes;
    private Integer seasonCount;
    private Integer episodeCount;
    private String posterPath;
    private String backdropPath;

    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<String> originCountries;

    private Double tmdbPopularity;
    private Instant detailFetchedAt;
    private Instant createdAt;
    private Instant updatedAt;

    protected Title() {
    }

    public Long getId() { return id; }
    public TitleType getType() { return type; }
    public Integer getTmdbId() { return tmdbId; }
    public String getImdbId() { return imdbId; }
    public String getTitleKo() { return titleKo; }
    public String getOriginalTitle() { return originalTitle; }
    public String getOriginalLanguage() { return originalLanguage; }
    public String getOverview() { return overview; }
    public LocalDate getReleaseDate() { return releaseDate; }
    public Integer getRuntimeMinutes() { return runtimeMinutes; }
    public Integer getSeasonCount() { return seasonCount; }
    public Integer getEpisodeCount() { return episodeCount; }
    public String getPosterPath() { return posterPath; }
    public String getBackdropPath() { return backdropPath; }
    public List<String> getOriginCountries() { return originCountries; }
    public Double getTmdbPopularity() { return tmdbPopularity; }
    public Instant getDetailFetchedAt() { return detailFetchedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
