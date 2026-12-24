package com.cosmetic.scm.master;

import java.util.Collection;
import java.util.List;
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

    interface CodeId {
        String getCode();
        Long getId();
    }

    @Query("select x.code as code, x.id as id from Partner x where lower(x.code) in :codes")
    List<CodeId> findCodeIds(@Param("codes") Collection<String> codes);

    /** 按 id 顺序锁多家单位，只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from Partner x where x.id in (:ids) order by x.id")
    List<Partner> lockByIds(@Param("ids") Collection<Long> ids);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from Partner x where x.id = :id")
    Optional<Partner> lockById(@Param("id") Long id);
}
