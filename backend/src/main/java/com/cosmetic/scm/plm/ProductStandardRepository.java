package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.StandardStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductStandardRepository extends JpaRepository<ProductStandard, Long> {

    boolean existsByChangeIdAndStatus(Long changeId, StandardStatus status);

    List<ProductStandard> findByFgItemIdOrderByVersionNoDesc(Long fgItemId);

    List<ProductStandard> findByFgItemIdInAndStatusIn(Collection<Long> fgItemIds, Collection<StandardStatus> statuses);

    List<ProductStandard> findByStatusOrderById(StandardStatus status);

    List<ProductStandard> findAllByOrderByFgItemIdAscVersionNoAsc();

    Optional<ProductStandard> findFirstByFgItemIdAndStatusOrderByVersionNoDesc(Long fgItemId, StandardStatus status);

    @Query("select coalesce(max(s.versionNo), 0) from ProductStandard s where s.fgItemId = :fgItemId")
    int maxVersion(@Param("fgItemId") Long fgItemId);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from ProductStandard x where x.id = :id")
    Optional<ProductStandard> lockById(@Param("id") Long id);
}
