package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.ConsistencyStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ConsistencyReviewRepository extends JpaRepository<ConsistencyReview, Long> {

    List<ConsistencyReview> findTop300ByOrderByIdDesc();

    List<ConsistencyReview> findAllByOrderByIdDesc();

    List<ConsistencyReview> findByStatusOrderById(ConsistencyStatus status);

    List<ConsistencyReview> findByFgItemIdInAndStatusIn(Collection<Long> fgItemIds, Collection<ConsistencyStatus> statuses);

    boolean existsByFgItemIdAndFactoryIdAndStatus(Long fgItemId, Long factoryId, ConsistencyStatus status);

    /** 每个成品 × 生产方最近一次有结论的审核。 */
    @Query("""
            select r from ConsistencyReview r where r.reviewedAt is not null and r.id = (
                select max(x.id) from ConsistencyReview x
                where x.fgItemId = r.fgItemId and x.factoryId = r.factoryId and x.reviewedAt is not null)
            """)
    List<ConsistencyReview> latestConcluded();

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from ConsistencyReview x where x.id = :id")
    Optional<ConsistencyReview> lockById(@Param("id") Long id);
}
