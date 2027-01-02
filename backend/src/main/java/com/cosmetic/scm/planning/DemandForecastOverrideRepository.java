package com.cosmetic.scm.planning;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DemandForecastOverrideRepository extends JpaRepository<DemandForecastOverride, Long> {

    List<DemandForecastOverride> findAllByOrderByPlanMonthAscItemIdAsc();

    List<DemandForecastOverride> findByPlanMonthIn(Collection<String> planMonths);

    Optional<DemandForecastOverride> findByItemIdAndPlanMonth(Long itemId, String planMonth);
}
