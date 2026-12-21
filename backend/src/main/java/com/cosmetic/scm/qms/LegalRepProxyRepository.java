package com.cosmetic.scm.qms;

import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.DelegationStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LegalRepProxyRepository extends JpaRepository<LegalRepProxy, Long> {

    List<LegalRepProxy> findAllByOrderByIdDesc();

    List<LegalRepProxy> findByStatus(DelegationStatus status);

    /** 法定代表人卸任时撤销被委托人：锁住法定代表人之后用加锁查询，等锁期间别人刚登记的也能看到。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from LegalRepProxy x where x.legalRepId = :legalRepId and x.status = :status order by x.id")
    List<LegalRepProxy> lockByLegalRepIdAndStatus(@Param("legalRepId") Long legalRepId, @Param("status") DelegationStatus status);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from LegalRepProxy x where x.id = :id")
    Optional<LegalRepProxy> lockById(@Param("id") Long id);
}
