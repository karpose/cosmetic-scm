package com.cosmetic.scm.master;

import java.util.Collection;
import java.util.List;

import com.cosmetic.scm.domain.RawMaterialStatus;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RawMaterialProfileRepository extends JpaRepository<RawMaterialProfile, Long> {

    List<RawMaterialProfile> findByItemIdInAndStatusOrderById(Collection<Long> itemIds, RawMaterialStatus status);

    List<RawMaterialProfile> findByItemIdOrderByIdDesc(Long itemId);

    List<RawMaterialProfile> findByStatusOrderById(RawMaterialStatus status);

    List<RawMaterialProfile> findByFilingProductsIsNotNullAndFilingAtIsNullOrderById();

    List<RawMaterialProfile> findAllByOrderByIdDesc();
}
