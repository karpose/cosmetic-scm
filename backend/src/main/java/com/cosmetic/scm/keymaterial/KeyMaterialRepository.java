package com.cosmetic.scm.keymaterial;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.KeyMaterialStatus;
import com.cosmetic.scm.domain.SupplyMode;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface KeyMaterialRepository extends JpaRepository<KeyMaterial, Long> {

    List<KeyMaterial> findAllByOrderByIdDesc();

    List<KeyMaterial> findByItemIdOrderById(Long itemId);

    Optional<KeyMaterial> findFirstByItemIdAndStatus(Long itemId, KeyMaterialStatus status);

    List<KeyMaterial> findByStatusOrderById(KeyMaterialStatus status);

    List<KeyMaterial> findByItemIdInOrderById(Collection<Long> itemIds);

    /** 在用成品的生效配方里有多少种品牌供料的原料。 */
    @Query("""
            select count(distinct l.itemId) from Bom b, BomLine l, Item fg, Item i
            where l.bomId = b.id and fg.id = b.fgItemId and i.id = l.itemId and fg.active = true and l.supplyMode = :mode and i.itemType = :type
            """)
    long countSuppliedMaterials(@Param("mode") SupplyMode mode, @Param("type") ItemType type);
}
