package com.cosmetic.scm.security;

import java.util.Set;

import org.springframework.security.core.context.SecurityContextHolder;

/** 按当前用户的角色判断业务权限。 */
public enum Capability {
    /** 管理员、采购、财务可查看采购侧单价和金额，包括应付和成本报表。 */
    VIEW_PURCHASE_PRICE("ROLE_ADMIN", "ROLE_PURCHASE", "ROLE_FINANCE"),

    /** 管理员、销售、财务可查看销售单价、客户协议价和客户应收，用于销售记录、结算和报表。 */
    VIEW_SALES_PRICE("ROLE_ADMIN", "ROLE_SALES", "ROLE_FINANCE"),

    /**
     * 毛利和现金流预测同时含采购侧（成本、应付）和销售侧（销售额、应收）的金额，要两种价格权限都有：管理员、财务
     * （2026-12-21 用户确认，采购和销售都不能看）。CapabilityTest 核对它是上面两项的交集。
     */
    VIEW_PROFIT_AND_CASH("ROLE_ADMIN", "ROLE_FINANCE"),

    /** 管理员、质量检验、质量安全负责人可查看和导出审计日志。AuditService 还有一份判断，待 #97 合并后改为调用这里。 */
    VIEW_AUDIT("ROLE_ADMIN", "ROLE_QA", "ROLE_QSO"),

    /** 管理员、主数据管理、质量检验、质量安全负责人、研发、法规注册可导出上线检查报告。 */
    EXPORT_GOLIVE("ROLE_ADMIN", "ROLE_MASTER_DATA", "ROLE_QA", "ROLE_QSO", "ROLE_RD", "ROLE_RA"),

    /** 管理员、质量安全负责人登记和导出记录管理台账（账号权限复核、备份恢复演练），查看演练附件。 */
    MANAGE_RECORDS("ROLE_ADMIN", "ROLE_QSO"),

    /** 管理员、质量检验、质量安全负责人可查看和导出质量管理体系运行报告；法定代表人和被委托人本人另按账号放行，见 QsoReportAccess。 */
    VIEW_QSO_REPORT("ROLE_ADMIN", "ROLE_QA", "ROLE_QSO"),

    /** 管理员、质量检验、质量安全负责人可查看、登记和导出从业人员健康和培训档案（含个人健康信息）。 */
    VIEW_STAFF_FILE("ROLE_ADMIN", "ROLE_QA", "ROLE_QSO"),

    /** 管理员、销售、质量检验、质量安全负责人可查看和导出发生不良反应者的信息和诊疗情况（消费者个人健康信息）。 */
    VIEW_ADVERSE_PERSON("ROLE_ADMIN", "ROLE_SALES", "ROLE_QA", "ROLE_QSO"),

    /** 除销售和只读以外的内部岗位可查看配方、每件用量和按配方算出的物料需求（2026-12-23 用户确认）。见 FormulaAccess。 */
    VIEW_FORMULA("ROLE_ADMIN", "ROLE_MASTER_DATA", "ROLE_PURCHASE", "ROLE_WAREHOUSE", "ROLE_PRODUCTION", "ROLE_QA", "ROLE_QSO", "ROLE_RD", "ROLE_RA", "ROLE_FINANCE"),

    /** 采购合同扫描件里可能有价格，只给能看采购价的岗位和签批合同的质量部。 */
    VIEW_SUPPLIER_CONTRACT_FILE("ROLE_ADMIN", "ROLE_PURCHASE", "ROLE_FINANCE", "ROLE_QA", "ROLE_QSO"),

    /** 只有管理员可导出账号、提醒发送记录等管理台账。 */
    ADMIN_LEDGER("ROLE_ADMIN");

    private final Set<String> roles;

    Capability(String... roles) {
        this.roles = Set.of(roles);
    }

    /** 当前用户具有任一允许的角色即通过，未登录时返回 false。 */
    public boolean granted() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> roles.contains(a.getAuthority()));
    }

    /** 返回允许的权限名（含 ROLE_ 前缀）的不可变集合。 */
    public Set<String> roles() {
        return roles;
    }
}
