package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FilingFactoryRepository extends JpaRepository<FilingFactory, Long> {

    List<FilingFactory> findByFilingIdInOrderById(Collection<Long> filingIds);

    /** 整批换掉时先删再写，直接执行才不会撞唯一约束。 */
    @Modifying(flushAutomatically = true)
    @Query("delete from FilingFactory x where x.filingId = :filingId")
    void deleteByFilingId(@Param("filingId") Long filingId);
}
