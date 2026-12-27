package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import com.cosmetic.scm.domain.FilingChangeItem;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FilingChangeRepository extends JpaRepository<FilingChange, Long> {

    boolean existsByFilingIdAndChangeItem(Long filingId, FilingChangeItem changeItem);

    List<FilingChange> findByFilingIdInOrderById(Collection<Long> filingIds);

    /** 整批换掉时先删再写，直接执行才不会撞唯一约束。 */
    @Modifying(flushAutomatically = true)
    @Query("delete from FilingChange x where x.filingId = :filingId")
    void deleteByFilingId(@Param("filingId") Long filingId);
}
