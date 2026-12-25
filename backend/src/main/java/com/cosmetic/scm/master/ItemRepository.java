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

    /** 这个主规格下的其他规格。 */
    @Query("select x.id from Item x where x.mainItemId = :mainId order by x.id")
    List<Long> findSpecIds(@Param("mainId") Long mainId);

    @Query("select x.mainItemId from Item x where x.id = :id")
    Long findMainItemIdById(@Param("id") Long id);

    List<Item> findByMainItemIdIsNotNull();

    /** 这个成品（主规格）的半成品，启用的最多一个。 */
    List<Item> findByBulkOfItemIdOrderById(Long productId);

    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Item x set x.mainItemId = :mainId, x.filingNo = :filingNo where x.id = :id")
    void setMainItem(@Param("id") Long id, @Param("mainId") Long mainId, @Param("filingNo") String filingNo);

    /**
     * 锁住同一产品的全部规格，按 id 顺序。mainId 是主规格。等锁期间可能刚好又关联了新的规格，所以锁到以后再看一次。
     * 只在写事务里用。
     */
    default List<Long> lockProduct(Long mainId) {
        while (true) {
            java.util.TreeSet<Long> ids = new java.util.TreeSet<>(findSpecIds(mainId));
            ids.add(mainId);
            lockByIds(ids);
            java.util.TreeSet<Long> now = new java.util.TreeSet<>(findSpecIds(mainId));
            now.add(mainId);
            if (ids.containsAll(now)) {
                now.remove(mainId);
                return List.copyOf(now);
            }
        }
    }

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
