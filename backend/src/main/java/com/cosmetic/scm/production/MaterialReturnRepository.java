package com.cosmetic.scm.production;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import com.cosmetic.scm.domain.MaterialReturnStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MaterialReturnRepository extends JpaRepository<MaterialReturn, Long> {

    List<MaterialReturn> findByMoIdOrderByIdDesc(Long moId);

    List<MaterialReturn> findByStatusOrderById(MaterialReturnStatus status);

    List<MaterialReturn> findByMoIdAndStatus(Long moId, MaterialReturnStatus status);

    long countByMoIdAndStatus(Long moId, MaterialReturnStatus status);

    /** 先锁生产单再用，所以要带上单子的 id。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MaterialReturn r where r.id = :id and r.moId = :moId")
    Optional<MaterialReturn> lockByIdAndMoId(@Param("id") Long id, @Param("moId") Long moId);

}
