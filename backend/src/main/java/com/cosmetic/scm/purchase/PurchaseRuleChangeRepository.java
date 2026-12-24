package com.cosmetic.scm.purchase;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PurchaseRuleChangeRepository extends JpaRepository<PurchaseRuleChange, Long> {

    List<PurchaseRuleChange> findTop50ByRuleCodeOrderByIdDesc(String ruleCode);
}
