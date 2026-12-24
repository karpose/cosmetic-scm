package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductStandardIngredientRepository extends JpaRepository<ProductStandardIngredient, Long> {

    List<ProductStandardIngredient> findByStandardIdInOrderByStandardIdAscLineNoAsc(Collection<Long> standardIds);
}
