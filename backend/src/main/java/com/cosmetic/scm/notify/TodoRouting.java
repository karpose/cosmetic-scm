package com.cosmetic.scm.notify;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;

/** 总览待办由哪些岗位处理。个人邮件只收自己岗位的事项；岗位由这里和各模块的 TodoProvider 指定。 */
final class TodoRouting {

    private static final Set<Role> QUALITY = Set.of(Role.QA, Role.QSO);

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("QC", QUALITY),
            Map.entry("SHIPMENT", Set.of(Role.WAREHOUSE, Role.PURCHASE)),
            Map.entry("RECEIPT_DISPUTE", Set.of(Role.PURCHASE)),
            Map.entry("PO_LATE", Set.of(Role.PURCHASE)),
            Map.entry("RFQ_AWARD", Set.of(Role.PURCHASE)),
            Map.entry("SUPPLIER_RETURN", QUALITY),
            Map.entry("SUPPLIER_RETURN_SHIP", Set.of(Role.WAREHOUSE, Role.PURCHASE)),
            Map.entry("SUPPLIER_RETURN_OFFLINE", Set.of(Role.PURCHASE)),
            Map.entry("REG_VIOLATION", QUALITY),
            Map.entry("COMPLIANCE_STALE", QUALITY),
            Map.entry("COMPLIANCE_MISSING", QUALITY),
            Map.entry("STABILITY_DUE", QUALITY),
            Map.entry("STABILITY_CONCLUDE", QUALITY),
            Map.entry("STABILITY_REVIEW", QUALITY),
            Map.entry("STABILITY_GAP", QUALITY),
            Map.entry("STABILITY_CORRECTION", Set.of(Role.QSO)),
            Map.entry("SPEC_REVIEW", QUALITY),
            Map.entry("NPD_PROPOSED", Set.of(Role.ADMIN)),
            Map.entry("NPD_LAUNCH", Set.of(Role.QSO)),
            Map.entry("NPD_LATE", Set.of(Role.MASTER_DATA)),
            Map.entry("DOC_APPROVE", Set.of(Role.QSO)),
            Map.entry("DOC_REVIEW", QUALITY),
            Map.entry("DOC_ACK", QUALITY),
            Map.entry("SELF_CHECK_APPROVE", Set.of(Role.QSO)),
            Map.entry("SELF_CHECK_DUE", QUALITY),
            Map.entry("QSO_DELEGATION_EXPIRING", Set.of(Role.QSO)),
            Map.entry("SALES_RECORD_GAPS", Set.of(Role.SALES, Role.MASTER_DATA, Role.ADMIN)),
            Map.entry("QSO_UNAUTHORIZED", Set.of(Role.ADMIN, Role.QSO)),
            Map.entry("OEM_QSO_MISSING", Set.of(Role.QA, Role.QSO)),
            Map.entry("OEM_QSO_REVIEW", Set.of(Role.QA, Role.QSO)),
            Map.entry("OEM_CONTRACT_APPROVE", Set.of(Role.QSO)),
            Map.entry("OEM_CONTRACT_EXPIRING", Set.of(Role.PURCHASE, Role.PRODUCTION, Role.QSO)),
            Map.entry("OEM_CONTRACT_MISSING", Set.of(Role.PRODUCTION, Role.PURCHASE, Role.QSO)),
            Map.entry("OEM_LICENSE_SCOPE", Set.of(Role.PRODUCTION, Role.PURCHASE, Role.QSO)),
            Map.entry("OEM_SUPERVISION_REVIEW", Set.of(Role.QSO)),
            Map.entry("OEM_SPEC_ACK", Set.of(Role.QA, Role.QSO)),
            Map.entry("OEM_SUPERVISION_DUE", Set.of(Role.QA, Role.QSO, Role.PRODUCTION)),
            Map.entry("BATCH_CORRECTION", Set.of(Role.QSO)),
            Map.entry("RETAIN_SITE_REPORT", Set.of(Role.QA, Role.QSO)),
            Map.entry("RETAIN_SITE_UNASSIGNED", Set.of(Role.QA)),
            Map.entry("RECALL_DRILL_REVIEW", Set.of(Role.QSO)),
            Map.entry("RECALL_DRILL_DUE", Set.of(Role.QA, Role.QSO)),
            Map.entry("DOC_ASSESS", QUALITY),
            Map.entry("DOC_COPY_RETRIEVE", QUALITY),
            Map.entry("ARTWORK_REVIEW", Set.of(Role.QSO)),
            Map.entry("ARTWORK_STALE", QUALITY),
            Map.entry("PROOF_SIGN", QUALITY),
            Map.entry("CHANGE_ASSESS", QUALITY),
            Map.entry("CHANGE_APPROVE", Set.of(Role.QSO)),
            Map.entry("CHANGE_ACTION", QUALITY),
            Map.entry("CHANGE_CLOSE", Set.of(Role.QSO)),
            Map.entry("STATEMENT_DISPUTE", Set.of(Role.PURCHASE)),
            Map.entry("STATEMENT_INVOICE_FIX", Set.of(Role.PURCHASE)),
            Map.entry("STATEMENT_APPROVE", Set.of(Role.FINANCE)),
            Map.entry("STATEMENT_PAY", Set.of(Role.FINANCE)),
            Map.entry("STATEMENT_REFUND", Set.of(Role.FINANCE)),
            Map.entry("AR_COLLECT", Set.of(Role.SALES, Role.FINANCE)),
            Map.entry("SO_UNPRICED", Set.of(Role.SALES, Role.FINANCE)),
            Map.entry("PRICE_EXPIRING", Set.of(Role.PURCHASE, Role.FINANCE)),
            Map.entry("RELEASE", Set.of(Role.QSO)),
            Map.entry("MO_ISSUE", Set.of(Role.PRODUCTION, Role.WAREHOUSE)),
            Map.entry("MO_COMPLETE", Set.of(Role.PRODUCTION, Role.WAREHOUSE)),
            Map.entry("OEM_REPORT", Set.of(Role.PRODUCTION)),
            Map.entry("LICENSE", Set.of(Role.PURCHASE, Role.QA, Role.QSO)),
            Map.entry("NEAR_EXPIRY", Set.of(Role.SALES, Role.WAREHOUSE)),
            Map.entry("EXPIRED_MATERIAL", Set.of(Role.WAREHOUSE, Role.QA, Role.QSO)),
            Map.entry("RECALL", Set.of(Role.QA, Role.QSO, Role.SALES)),
            Map.entry("ADVERSE", QUALITY),
            Map.entry("COMPLAINT", QUALITY),
            Map.entry("RETURN", QUALITY),
            Map.entry("DEALER_ORDER", Set.of(Role.SALES)),
            Map.entry("CHANNEL_FAILED", Set.of(Role.SALES)),
            Map.entry("SERIAL_ANOMALY", Set.of(Role.QA, Role.QSO, Role.SALES)),
            Map.entry("DEVIATION", QUALITY),
            Map.entry("CAPA", QUALITY),
            Map.entry("SUPPLIER_AUDIT", Set.of(Role.QA, Role.QSO, Role.PURCHASE)),
            Map.entry("RETAIN", QUALITY),
            Map.entry("EQUIPMENT", Set.of(Role.QA, Role.QSO, Role.PRODUCTION)),
            Map.entry("FORMULA", Set.of(Role.QSO)),
            Map.entry("FILING", Set.of(Role.QA, Role.QSO, Role.MASTER_DATA)));

    private TodoRouting() {
    }

    static Set<String> kinds() {
        return ROUTES.keySet();
    }

    static boolean concerns(String kind, Set<Role> roles, List<TodoProvider> providers) {
        if (concerns(kind, roles)) {
            return true;
        }
        for (TodoProvider provider : providers) {
            Set<Role> target = provider.routes().get(kind);
            if (target != null && roles.stream().anyMatch(target::contains)) {
                return true;
            }
        }
        return false;
    }

    static boolean concerns(String kind, Set<Role> roles) {
        Set<Role> target = ROUTES.get(kind);
        return target != null && roles.stream().anyMatch(target::contains);
    }
}
