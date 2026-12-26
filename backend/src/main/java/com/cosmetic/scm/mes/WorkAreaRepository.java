package com.cosmetic.scm.mes;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WorkAreaRepository extends JpaRepository<WorkArea, Long> {

    List<WorkArea> findAllByOrderByName();

    boolean existsByNameIgnoreCase(String name);

    /** 开工前清场时先锁单子再锁区域：两张单同时要用同一个区域时，后到的能看到先到的已经占用。只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from WorkArea a where a.id = :id")
    Optional<WorkArea> lockById(@Param("id") Long id);
}
