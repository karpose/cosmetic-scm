package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductStandardLineRepository extends JpaRepository<ProductStandardLine, Long> {

    List<ProductStandardLine> findByStandardIdInOrderByStandardIdAscLineNoAsc(Collection<Long> standardIds);
}
