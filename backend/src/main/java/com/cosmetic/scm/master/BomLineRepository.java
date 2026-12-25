package com.cosmetic.scm.master;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BomLineRepository extends JpaRepository<BomLine, Long> {

    /** 当前配方里和法规目录有关的行：[BomLine, Item, RegulatedSubstance]。只查有关的，不扫全表。 */
    @org.springframework.data.jpa.repository.Query("""
            select l, i, r from BomLine l, Item i, RegulatedSubstance r
            where l.itemId = i.id and i.inci is not null and lower(trim(i.inci)) = r.inciKey and r.active = true
            """)
    java.util.List<Object[]> findLinesOfRegulatedItems();

    /** 物料 INCI 和目录条目的别名相同的配方行：[BomLine, Item, RegulatedSubstance]。 */
    @org.springframework.data.jpa.repository.Query("""
            select l, i, r from BomLine l, Item i, RegulatedAlias a, RegulatedSubstance r
            where l.itemId = i.id and i.inci is not null and lower(trim(i.inci)) = a.aliasKey and a.substanceId = r.id and r.active = true
            """)
    java.util.List<Object[]> findLinesMatchedByAlias();

    /** 物料 CAS 号和目录条目的 CAS 号相同的配方行：[BomLine, Item, RegulatedSubstance]。 */
    @org.springframework.data.jpa.repository.Query("""
            select l, i, r from BomLine l, Item i, RegulatedCas c, RegulatedSubstance r
            where l.itemId = i.id and i.casNo is not null and i.casNo = c.cas and c.substanceId = r.id and r.active = true
            """)
    java.util.List<Object[]> findLinesMatchedByCas();

    /** 没有对上目录，也要检查物料自身填写的限量。 */
    @Query("""
            select distinct l.bomId from BomLine l, Item i
            where l.itemId = i.id and i.itemType = com.cosmetic.scm.domain.ItemType.RM and i.limitPct is not null
            """)
    List<Long> findBomIdsWithLimitedRawMaterials();

    /** 用到的原料里，签批过的组成有组分和目录对得上的配方。 */
    @Query("""
            select distinct l.bomId from BomLine l, RawMaterialProfile p, RawMaterialComponent c
            where l.itemId = p.itemId and c.profileId = p.id and p.status = com.cosmetic.scm.domain.RawMaterialStatus.APPROVED
              and (exists (select r.id from RegulatedSubstance r where r.active = true and r.inciKey = c.inciKey)
                or exists (select a.id from RegulatedAlias a where a.aliasKey = c.inciKey)
                or exists (select n.id from RegulatedCas n where n.cas = c.casNo))
            """)
    List<Long> findBomIdsWithRegulatedComponents();

    /** 这些物料里哪些是原料：分段委托的单子按原料、包材拆用料。 */
    @Query("select i.id from Item i where i.id in :ids and i.itemType = com.cosmetic.scm.domain.ItemType.RM")
    List<Long> findRawIds(@org.springframework.data.repository.query.Param("ids") java.util.Collection<Long> ids);

    List<BomLine> findByBomIdOrderByLineNo(Long bomId);

    List<BomLine> findByBomIdInOrderByBomIdAscLineNoAsc(java.util.Collection<Long> bomIds);

    @Modifying
    @Query("delete from BomLine l where l.bomId = :bomId")
    void deleteByBomId(@Param("bomId") Long bomId);
}
