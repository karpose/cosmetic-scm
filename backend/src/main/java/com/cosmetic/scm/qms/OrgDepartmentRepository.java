package com.cosmetic.scm.qms;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrgDepartmentRepository extends JpaRepository<OrgDepartment, Long> {

    List<OrgDepartment> findAllByOrderByActiveDescNameAsc();

    List<OrgDepartment> findByActiveTrueOrderByNameAsc();

    boolean existsByName(String name);

    boolean existsByNameAndIdNot(String name, Long id);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from OrgDepartment x where x.id = :id")
    Optional<OrgDepartment> lockById(@Param("id") Long id);
}
