package com.cosmetic.scm.qms;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SupplierAuditRepository extends JpaRepository<SupplierAudit, Long> {

    @org.springframework.data.jpa.repository.Query("select distinct a.partnerId from SupplierAudit a where a.partnerId in :ids")
    List<Long> auditedPartnerIds(@org.springframework.data.repository.query.Param("ids") java.util.Collection<Long> ids);

    List<SupplierAudit> findTop300ByOrderByIdDesc();

    List<SupplierAudit> findAllByOrderByIdDesc();

    List<SupplierAudit> findByPartnerIdOrderByAuditDateDescIdDesc(Long partnerId);

    /** 有过审核记录的单位。 */
    @org.springframework.data.jpa.repository.Query("select distinct a.partnerId from SupplierAudit a")
    java.util.Set<Long> findAuditedPartnerIds();

    /** 每家单位只取最近一次审核，同日以主键较大的记录为准。 */
    @org.springframework.data.jpa.repository.Query("""
            select a from SupplierAudit a where not exists (
                select b.id from SupplierAudit b where b.partnerId = a.partnerId
                and (b.auditDate > a.auditDate or (b.auditDate = a.auditDate and b.id > a.id))
            )
            """)
    List<SupplierAudit> findLatestPerPartner();

    List<SupplierAudit> findByPartnerIdIn(java.util.Collection<Long> partnerIds);
}
