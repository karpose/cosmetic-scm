package com.cosmetic.scm.purchase;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import com.cosmetic.scm.domain.RequestStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PurchaseRequestRepository extends JpaRepository<PurchaseRequest, Long> {

    List<PurchaseRequest> findTop300ByOrderByIdDesc();

    List<PurchaseRequest> findAllByOrderByIdDesc();

    List<PurchaseRequest> findByStatusInOrderById(Collection<RequestStatus> statuses);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PurchaseRequest r where r.id = :id")
    Optional<PurchaseRequest> lockById(@Param("id") Long id);

    /** 这些申请行所属的申请，按 id 顺序锁。只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from PurchaseRequest r where r.id in
              (select l.requestId from PurchaseRequestLine l where l.id in :lineIds) order by r.id""")
    List<PurchaseRequest> lockByLineIds(@Param("lineIds") Collection<Long> lineIds);
}
