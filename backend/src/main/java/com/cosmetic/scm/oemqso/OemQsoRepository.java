package com.cosmetic.scm.oemqso;

import java.util.Collection;
import java.util.List;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface OemQsoRepository extends JpaRepository<OemQso, Long> {
    List<OemQso> findByPartnerIdOrderByEffectiveFromDescIdDesc(Long partnerId);

    List<OemQso> findByPartnerIdInAndVoidedFalse(Collection<Long> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<OemQso> findByPartnerIdAndVoidedFalseOrderByEffectiveFromDesc(Long partnerId);
}
