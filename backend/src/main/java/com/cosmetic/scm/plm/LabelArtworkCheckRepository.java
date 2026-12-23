package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LabelArtworkCheckRepository extends JpaRepository<LabelArtworkCheck, Long> {

    List<LabelArtworkCheck> findByArtworkIdInOrderById(Collection<Long> artworkIds);
}
