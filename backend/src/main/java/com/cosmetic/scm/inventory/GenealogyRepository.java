package com.cosmetic.scm.inventory;

import java.util.List;

import com.cosmetic.scm.domain.ArtworkStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GenealogyRepository extends JpaRepository<BatchGenealogy, Long> {

    List<BatchGenealogy> findByChildBatchId(Long childBatchId);

    List<BatchGenealogy> findByChildBatchIdIn(java.util.Collection<Long> childBatchIds);

    List<BatchGenealogy> findByParentBatchId(Long parentBatchId);

    List<BatchGenealogy> findByParentBatchIdIn(java.util.Collection<Long> parentBatchIds);

    List<BatchGenealogy> findByExtBatchNo(String extBatchNo);

    interface PackagingGap {
        Long getChildId();
        String getBatchNo();
    }

    /**
     * 完工谱系已扣减退料。只有内部批次有包材放行核对记录。
     * 只列物料检验放行时已经有批准过的设计稿、却没记下核对的包材批次：期初导入的批次不做核对，
     * 设计稿批准之前就放行的批次当时无稿可核，都不算缺记录。设计稿换版后旧版是“已替代”，批准时间仍在。
     */
    @Query("""
            select distinct g.childBatchId as childId, b.batchNo as batchNo
            from BatchGenealogy g join Batch b on b.id = g.parentBatchId
            join Item i on i.id = b.itemId
            where g.childBatchId in :children and b.artworkId is null
              and i.itemType = com.cosmetic.scm.domain.ItemType.PK
              and b.sourceType <> com.cosmetic.scm.domain.SourceType.OPEN
              and exists (select d.id from QualityDecision d where d.batchId = b.id
                    and d.stage = com.cosmetic.scm.domain.QcStage.MATERIAL_QC
                    and d.decision = com.cosmetic.scm.domain.Decision.RELEASED
                    and exists (select a.id from LabelArtwork a where a.pkItemId = b.itemId
                          and a.status in :approved and a.approvedAt is not null and a.approvedAt <= d.signedAt))
            order by g.childBatchId, b.batchNo
            """)
    List<PackagingGap> packagingGaps(@Param("children") List<Long> children, @Param("approved") java.util.Collection<ArtworkStatus> approved);
}
