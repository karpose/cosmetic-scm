package com.cosmetic.scm.master;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.ItemType;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ItemRepository extends JpaRepository<Item, Long> {

    boolean existsByCode(String code);

    List<Item> findByItemTypeOrderByCode(ItemType itemType);

    List<Item> findByItemTypeAndActiveTrueAndCodeIn(ItemType itemType, List<String> codes);

    interface CodeId {
        String getCode();
        Long getId();
    }

    @Query("select x.code as code, x.id as id from Item x where lower(x.code) in :codes")
    List<CodeId> findCodeIds(@Param("codes") Collection<String> codes);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from Item x where x.id in (:ids) order by x.id")
    List<Item> lockByIds(@Param("ids") Collection<Long> ids);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from Item x where x.id = :id")
    Optional<Item> lockById(@Param("id") Long id);
}
