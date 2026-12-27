package com.cosmetic.scm.keymaterial;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.KeyMaterialStatus;
import com.cosmetic.scm.domain.RetainStatus;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.inventory.Batch;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface RawSampleRepository extends JpaRepository<RawSample, Long> {

    /** 一批的有效留样（dup_key 就是批次 id）。 */
    Optional<RawSample> findByDupKey(Long batchId);

    List<RawSample> findTop300ByOrderByIdDesc();

    List<RawSample> findAllByOrderByIdDesc();

    List<RawSample> findByCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderById(LocalDateTime from, LocalDateTime to);

    /** 保存期已满、还没处理的。 */
    List<RawSample> findByStatusAndDupKeyIsNotNullAndRetainUntilBeforeOrderByRetainUntil(RetainStatus status, LocalDate today);

    /** 存放位置在某个留样区域里的在库留样：位置以区域名称开头，或等于区域编码。 */
    @Query("select s from RawSample s where s.status = :status and s.dupKey is not null "
            + "and (s.location like concat(:name, '%') or s.location = :code) order by s.id")
    List<RawSample> findHeldIn(@Param("status") RetainStatus status, @Param("name") String name, @Param("code") String code);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from RawSample x where x.id = :id and x.batchId = :batchId")
    Optional<RawSample> lockByIdAndBatchId(@Param("id") Long id, @Param("batchId") Long batchId);

    /** 更正批次有效期时用，先锁批次。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from RawSample x where x.dupKey = :batchId and x.status = :status")
    Optional<RawSample> lockValid(@Param("batchId") Long batchId, @Param("status") RetainStatus status);

    /** 该留样还没留的关键原料批次：待检的，以及列入目录以后收货、已经放行（或放行后冻结）的；没有库存的留不了，不列。 */
    @Query("""
            select b from Batch b, KeyMaterial k
            where k.itemId = b.itemId and k.status = :listed and b.sourceType = :source
            and (b.status = :quarantine or (b.status in :released and b.createdAt >= k.effectiveFrom))
            and not exists (select s.id from RawSample s where s.dupKey = b.id)
            and exists (select t.id from Stock t where t.batchId = b.id and t.qty > 0)
            order by b.id
            """)
    List<Batch> withoutSample(@Param("listed") KeyMaterialStatus listed, @Param("source") SourceType source,
                              @Param("quarantine") BatchStatus quarantine, @Param("released") Collection<BatchStatus> released);
}
