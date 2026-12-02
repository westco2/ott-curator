package dev.seomyeongin.ott.domain;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "provider")
public class Provider {

    @Id
    private Integer id;
    private String name;
    private String logoPath;
    private Integer displayPriority;
    private boolean enabled;
    private Instant updatedAt;

    protected Provider() {
    }

    public Integer getId() { return id; }
    public String getName() { return name; }
    public String getLogoPath() { return logoPath; }
    public Integer getDisplayPriority() { return displayPriority; }
    public boolean isEnabled() { return enabled; }
    public Instant getUpdatedAt() { return updatedAt; }
}
