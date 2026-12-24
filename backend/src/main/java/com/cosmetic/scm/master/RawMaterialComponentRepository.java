package com.cosmetic.scm.master;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RawMaterialComponentRepository extends JpaRepository<RawMaterialComponent, Long> {

    List<RawMaterialComponent> findByProfileIdInOrderByProfileIdAscLineNoAsc(Collection<Long> profileIds);
}
