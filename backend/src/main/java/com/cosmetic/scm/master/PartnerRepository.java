package com.cosmetic.scm.master;

import java.util.Optional;
import java.util.Set;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PartnerRepository extends JpaRepository<Partner, Long> {

    boolean existsByCode(String code);

    Optional<Partner> findByCode(String code);

    /** 只查编码，不把实体读进持久化上下文，之后还要加锁读。 */
    @Query("select x.code from Partner x")
    Set<String> findAllCodes();

    @Query("select x.id from Partner x where x.code = :code")
    Optional<Long> findIdByCode(@Param("code") String code);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from Partner x where x.id = :id")
    Optional<Partner> lockById(@Param("id") Long id);
}
