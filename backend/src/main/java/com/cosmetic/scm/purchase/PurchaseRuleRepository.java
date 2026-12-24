package com.cosmetic.scm.purchase;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface PurchaseRuleRepository extends JpaRepository<PurchaseRule, Long> {

    @Query("select r from PurchaseRule r where r.id = 1")
    PurchaseRule current();

    /**
     * 只在写事务里用。改规则和登记供应商审核都先锁它，再锁单位：
     * 否则改规则时正在登记的“有条件合格”会按旧规则算，漏在名录外面或留在里面。
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PurchaseRule r where r.id = 1")
    PurchaseRule lockCurrent();
}
