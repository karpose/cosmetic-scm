package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LabelArtworkMakerRepository extends JpaRepository<LabelArtworkMaker, Long> {

    List<LabelArtworkMaker> findByArtworkIdInOrderById(Collection<Long> artworkIds);

    /** 更正时整批换掉，先删再写，直接执行才不会撞唯一约束。旧值记在审计里。 */
    @Modifying(flushAutomatically = true)
    @Query("delete from LabelArtworkMaker m where m.artworkId = :artworkId")
    void deleteByArtworkId(@Param("artworkId") Long artworkId);
}
