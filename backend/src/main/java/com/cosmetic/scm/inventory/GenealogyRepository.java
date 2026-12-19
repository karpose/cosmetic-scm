package com.cosmetic.scm.inventory;

import java.util.List;

import com.cosmetic.scm.domain.ArtworkStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GenealogyRepository extends JpaRepository<BatchGenealogy, Long> {

    List<BatchGenealogy> findByChildBatchId(Long childBatchId);

    List<BatchGenealogy> findByParentBatchId(Long parentBatchId);

    List<BatchGenealogy> findByExtBatchNo(String extBatchNo);

    interface PackagingGap {
        Long getChildId();
        String getBatchNo();
    }

    /** 完工谱系已扣减退料。只有内部批次有包材放行核对记录。 */
    @Query("""
            select distinct g.childBatchId as childId, b.batchNo as batchNo
            from BatchGenealogy g join Batch b on b.id = g.parentBatchId
            join Item i on i.id = b.itemId
            where g.childBatchId in :children and b.artworkId is null
              and i.itemType = com.cosmetic.scm.domain.ItemType.PK
              and exists (select a.id from LabelArtwork a where a.pkItemId = b.itemId and a.status = :status)
            order by g.childBatchId, b.batchNo
            """)
    List<PackagingGap> packagingGaps(@Param("children") List<Long> children, @Param("status") ArtworkStatus status);
}
