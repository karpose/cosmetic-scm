package com.cosmetic.scm.audit;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditRepository extends JpaRepository<AuditLog, Long> {

    List<AuditLog> findAllByOrderByIdDesc(Pageable pageable);

    /** 某类操作的最近一条，启动时比对管控参数生效值用。 */
    java.util.Optional<AuditLog> findFirstByActionOrderByIdDesc(String action);

    /** 按时间范围查，q 为空串时不过滤关键字。 */
    @Query("""
            select a from AuditLog a
            where a.createdAt >= :from and a.createdAt < :to
              and (:q = ''
               or lower(a.target) like lower(concat('%', :q, '%'))
               or lower(a.action) like lower(concat('%', :q, '%'))
               or ((a.moneyRelated = false
                    or (:purchase = true and a.action not in :salesActions)
                    or (:sales = true and a.action in :salesActions)) and lower(a.detail) like lower(concat('%', :q, '%')))
               or lower(a.username) like lower(concat('%', :q, '%')))
            order by a.id desc
            """)
    List<AuditLog> searchRange(@Param("from") java.time.LocalDateTime from, @Param("to") java.time.LocalDateTime to,
                               @Param("q") String q, @Param("purchase") boolean purchase, @Param("sales") boolean sales,
                               @Param("salesActions") java.util.Set<String> salesActions, Pageable pageable);

    @Query("""
            select a from AuditLog a
            where lower(a.target) like lower(concat('%', :q, '%'))
               or lower(a.action) like lower(concat('%', :q, '%'))
               or ((a.moneyRelated = false
                    or (:purchase = true and a.action not in :salesActions)
                    or (:sales = true and a.action in :salesActions)) and lower(a.detail) like lower(concat('%', :q, '%')))
               or lower(a.username) like lower(concat('%', :q, '%'))
            order by a.id desc
            """)
    List<AuditLog> search(@Param("q") String q, @Param("purchase") boolean purchase, @Param("sales") boolean sales,
                               @Param("salesActions") java.util.Set<String> salesActions, Pageable pageable);

    interface DailyCount {
        LocalDate getLogDate();
        long getTotal();
    }

    /** 只数业务动作：登录、改密、导出、手工发提醒这类不涉及业务数据的记录不算，否则当天有人登录就看不出断档。 */
    @Query("""
            select cast(a.createdAt as LocalDate) as logDate, count(a) as total from AuditLog a
            where a.createdAt >= :start and a.createdAt < :end
              and a.action not in :excluded and a.action not like '导出%'
            group by cast(a.createdAt as LocalDate)
            """)
    List<DailyCount> businessDailyCounts(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end,
                                         @Param("excluded") java.util.Collection<String> excluded);

    /** 用实际建单、开案或签批时间，避免把补录的业务日期当作操作日。 */
    @Query("""
            select cast(x.createdAt as LocalDate) from PurchaseOrder x where x.createdAt >= :start and x.createdAt < :end
            union
            select cast(x.createdAt as LocalDate) from MfgOrder x where x.createdAt >= :start and x.createdAt < :end
            union
            select cast(x.createdAt as LocalDate) from SalesOrder x where x.createdAt >= :start and x.createdAt < :end
            union
            select cast(x.createdAt as LocalDate) from SalesReturn x where x.createdAt >= :start and x.createdAt < :end
            union
            select cast(x.createdAt as LocalDate) from SupplierReturn x where x.createdAt >= :start and x.createdAt < :end
            union
            select cast(x.createdAt as LocalDate) from StockTxn x where x.createdAt >= :start and x.createdAt < :end
            union
            select cast(x.createdAt as LocalDate) from Complaint x where x.createdAt >= :start and x.createdAt < :end
            union
            select cast(x.createdAt as LocalDate) from Deviation x where x.createdAt >= :start and x.createdAt < :end
            union
            select cast(x.createdAt as LocalDate) from Capa x where x.createdAt >= :start and x.createdAt < :end
            union
            select cast(x.createdAt as LocalDate) from CauseCheck x where x.createdAt >= :start and x.createdAt < :end
            union
            select cast(x.openedAt as LocalDate) from Recall x where x.openedAt >= :start and x.openedAt < :end
            union
            select cast(x.signedAt as LocalDate) from QualityDecision x where x.signedAt >= :start and x.signedAt < :end
            """)
    List<LocalDate> businessDays(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);
}
