package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductClaimRepository extends JpaRepository<ProductClaim, Long> {

    List<ProductClaim> findByFgItemIdInOrderById(Collection<Long> fgItemIds);

    /** 整批换掉时先删再写，直接执行才不会撞唯一约束。 */
    @Modifying(flushAutomatically = true)
    @Query("delete from ProductClaim x where x.fgItemId = :fgItemId")
    void deleteByFgItemId(@Param("fgItemId") Long fgItemId);
}
