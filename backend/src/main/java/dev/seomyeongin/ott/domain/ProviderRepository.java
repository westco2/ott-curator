package dev.seomyeongin.ott.domain;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProviderRepository extends JpaRepository<Provider, Integer> {

    List<Provider> findByEnabledTrueOrderByDisplayPriorityAsc();
}
