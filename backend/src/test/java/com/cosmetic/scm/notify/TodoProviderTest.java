package com.cosmetic.scm.notify;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.dashboard.TodoRouting;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.storage.StorageMonitorService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:scm-todo-provider;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "scm.transport.record-grace-days=0" // 示例数据当天的发运也进待办，核对顺序
})
class TodoProviderTest {

    @Autowired List<TodoProvider> providers;
    @Autowired DashboardService dashboard;
    @Autowired StorageMonitorService storage;
    @Autowired TimeProvider time;

    @Test
    void eachKindHasOneRouteDeclaration() {
        Set<String> kinds = new HashSet<>(TodoRouting.kinds());
        for (TodoProvider provider : providers) {
            for (String kind : provider.routes().keySet()) {
                assertThat(kinds.add(kind)).as("待办类型重复声明：%s", kind).isTrue();
            }
        }
    }

    @Test
    @Transactional
    void storageExcursionPrecedesMissingTransportRecord() {
        // 示例主仓 5 天前超温后已恢复。只有最新一条仍超限才进贮存待办。
        Long id = storage.areas().stream().filter(a -> "WH-MAIN-A".equals(a.code())).findFirst().orElseThrow().id();
        storage.record(id, new StorageMonitorService.RecordReq(time.now(), new BigDecimal("31.6"), new BigDecimal("50"), null, null));

        assertThat(dashboard.summary().todos()).extracting(DashboardService.Todo::kind)
                .containsSubsequence("STORAGE_EXCURSION", "TRANSPORT_RECORD_MISSING");
        // 每个实现产生的待办类型都在自己的 routes() 里声明了岗位
        for (TodoProvider provider : providers) {
            assertThat(provider.todos()).extracting(DashboardService.Todo::kind)
                    .as(provider.getClass().getSimpleName()).allMatch(provider.routes()::containsKey);
        }
    }

    /** 各模块的待办在总览里的先后顺序沿用迁出前 DashboardService 里的写法，@Order 改了这里要跟着改。 */
    @Test
    void providersKeepTheOriginalDashboardOrder() {
        assertThat(providers).extracting(p -> p.getClass().getSimpleName()).containsExactly(
                "RegulatoryTodoProvider", "RawMaterialTodoProvider", "PlmReviewTodoProvider", "FilingTodoProvider", "ConsistencyTodoProvider", "ProductTodoProvider", "SalesRecordTodoProvider", "OrgTodoProvider", "StaffTodoProvider", "QsoTodoProvider",
                "OemContractTodoProvider", "OemSupervisionTodoProvider", "OemSupplyTodoProvider", "OemMaterialTodoProvider",
                "PlanningTodoProvider", "InventoryTodoProvider", "StorageTodoProvider", "TransportTodoProvider", "BatchCorrectionTodoProvider", "RetainSiteTodoProvider", "RetainObservationTodoProvider",
                "RecordTodoProvider", "RecallReportTodoProvider", "RecallDrillTodoProvider", "ComplaintTodoProvider", "CauseCheckTodoProvider", "SelfCheckTodoProvider", "PlmControlTodoProvider", "QualitySpecTodoProvider",
                "SupplierPriceTodoProvider", "PurchaseRequestTodoProvider", "PoPriceTodoProvider", "ReplacementTodoProvider", "ReceiptCheckTodoProvider", "SupplierFileTodoProvider", "SupplierAuditTodoProvider", "FeeChangeTodoProvider", "OemOrderTodoProvider", "MesTodoProvider", "OemChargeTodoProvider", "PrepaymentTodoProvider", "ApprovedMaterialTodoProvider", "PurchaseFeeTodoProvider", "KeyMaterialTodoProvider", "StabilityTodoProvider");
        // 示例数据里有的类型：主线的发货在前，各模块的在中间，缺单价和退货等在后
        assertThat(dashboard.summary().todos()).extracting(DashboardService.Todo::kind).containsSubsequence(
                "SHIPMENT", "COMPLIANCE_MISSING", "DOC_APPROVE", "ARTWORK_REVIEW", "SALES_RECORD_GAPS", "OEM_CONTRACT_APPROVE",
                "OEM_SUPERVISION_REVIEW", "OEM_SPEC_ACK", "TRANSPORT_RECORD_MISSING", "RETAIN_SITE_REPORT", "CHANGE_ASSESS",
                "NPD_PROPOSED", "SPEC_REVIEW", "FG_FACTORY_TEST", "STABILITY_DUE", "SO_UNPRICED", "RETURN", "QC");
    }

    @Test
    void routesToExactlyTheResponsibleRoles() {
        assertRoles("PRODUCT_STANDARD_APPROVE", Role.QSO);
        assertRoles("PRODUCT_STANDARD", Role.MASTER_DATA, Role.QA);
        assertRoles("RAW_MATERIAL_APPROVE", Role.QSO);
        assertRoles("RAW_MATERIAL_FILING", Role.QA, Role.QSO);
        assertRoles("RAW_MATERIAL_MISSING", Role.MASTER_DATA, Role.PURCHASE, Role.QA);
        assertRoles("OEM_RESULT_ACK", Role.QA, Role.QSO);
        assertRoles("MO_APPROVAL", Role.PRODUCTION);
        assertRoles("MO_CHANGE", Role.PRODUCTION);
        assertRoles("ROUTING_APPROVE", Role.QSO);
        assertRoles("MATERIAL_RETURN", Role.QA, Role.QSO);
        assertRoles("MO_FACTORY_DISPUTE", Role.PRODUCTION);
        assertRoles("MO_FACTORY_REPLY", Role.PRODUCTION);
        assertRoles("MO_FACTORY_PROMISE", Role.PRODUCTION);
        assertRoles("OEM_REPORT_RETURNED", Role.PRODUCTION);
        assertRoles("OEM_RECEIPT_MISSING", Role.PRODUCTION, Role.WAREHOUSE);
        assertRoles("OEM_RECEIPT_DIFF", Role.QA, Role.QSO);
        assertRoles("OEM_COUNT_DUE", Role.WAREHOUSE, Role.QA);
        assertRoles("OEM_COUNT_DIFF", Role.QA, Role.QSO);
        assertRoles("OEM_STOPPED_MATERIAL", Role.PRODUCTION, Role.WAREHOUSE, Role.QA, Role.QSO);
        assertRoles("OEM_DESTROY_PROOF", Role.QA, Role.QSO);
        assertRoles("STORAGE_EXCURSION", Role.WAREHOUSE, Role.QA, Role.QSO);
        assertRoles("STOCK_CHECK_DUE", Role.WAREHOUSE, Role.QA);
        assertRoles("STOCK_CHECK_ABNORMAL", Role.QA, Role.QSO);
        assertRoles("STORAGE_RECORD_MISSING", Role.WAREHOUSE, Role.QA);
        assertRoles("TRANSPORT_NONCONFORM", Role.WAREHOUSE, Role.QA, Role.QSO);
        assertRoles("TRANSPORT_RECORD_MISSING", Role.WAREHOUSE, Role.SALES, Role.PRODUCTION, Role.QA);
        assertRoles("ACCESS_REVIEW", Role.ADMIN, Role.QSO);
        assertRoles("BACKUP_DRILL", Role.ADMIN, Role.QSO);
        assertRoles("RELEASE", Role.QSO);
        // 从总览迁到各模块的类型，岗位和迁出前一样
        assertRoles("REG_VIOLATION", Role.QA, Role.QSO);
        assertRoles("REG_UPCOMING", Role.QA, Role.QSO);
        assertRoles("SALES_RECORD_GAPS", Role.SALES, Role.MASTER_DATA, Role.ADMIN);
        assertRoles("OEM_CONTRACT_EXPIRING", Role.PURCHASE, Role.PRODUCTION, Role.QSO);
        assertRoles("OEM_CHANGE_ASSESS", Role.QSO);
        assertRoles("OEM_STOPPED_ORDERS", Role.QA, Role.QSO, Role.PRODUCTION);
        assertRoles("OEM_SUPERVISION_DUE", Role.QA, Role.QSO, Role.PRODUCTION);
        assertRoles("RETAIN_SITE_UNASSIGNED", Role.QA);
        assertRoles("NPD_LATE", Role.MASTER_DATA);
        assertRoles("PRICE_EXPIRING", Role.PURCHASE, Role.FINANCE);
        assertRoles("PO_PRICE_CHANGE", Role.PURCHASE, Role.FINANCE);
        assertRoles("PURCHASE_REQUEST_APPROVE", Role.PURCHASE);
        assertRoles("PURCHASE_REQUEST_ORDER", Role.PURCHASE);
        assertRoles("PURCHASE_REQUEST_RETURNED", Role.PRODUCTION, Role.WAREHOUSE, Role.QA, Role.QSO);
        assertRoles("REPLACEMENT_LATE", Role.PURCHASE);
        assertRoles("REPLACEMENT_SHIPPED", Role.WAREHOUSE, Role.PURCHASE);
        assertRoles("RECEIPT_CHECK", Role.WAREHOUSE, Role.PURCHASE);
        assertRoles("RECEIPT_ISSUE", Role.QA, Role.QSO, Role.PURCHASE);
        assertRoles("SUPPLIER_CONTRACT_SIGN", Role.QSO);
        assertRoles("SUPPLIER_CONTRACT_MISSING", Role.PURCHASE);
        assertRoles("SUPPLIER_LICENSE", Role.PURCHASE, Role.QA);
        assertRoles("SUPPLIER_CHANGE_ASSESS", Role.QA, Role.QSO);
        assertRoles("SUPPLIER_RECTIFY", Role.QA);
        assertRoles("OEM_FEE_CHANGE", Role.PURCHASE, Role.FINANCE);
        assertRoles("APPROVED_MATERIAL_SIGN", Role.QSO);
        assertRoles("APPROVED_MATERIAL_GAP", Role.PURCHASE, Role.QA);
        assertRoles("APPROVED_MATERIAL_BATCH", Role.QA, Role.QSO);
        assertRoles("KEY_MATERIAL_SIGN", Role.QSO);
        assertRoles("RAW_SAMPLE_MISSING", Role.QA, Role.QSO);
        assertRoles("RAW_SAMPLE_EXPIRED", Role.QA, Role.QSO);
        assertRoles("STABILITY_CORRECTION", Role.QSO);
        assertRoles("ORG_LEGAL_REP", Role.ADMIN, Role.QSO);
        assertRoles("QSO_DELEGATION_CONSENT", Role.QSO);
        assertRoles("STAFF_HEALTH", Role.QA, Role.QSO);
        assertRoles("TRAINING_PLAN_APPROVE", Role.QSO);
        assertRoles("QSO_EVALUATION", Role.ADMIN);
        assertRoles("QSO_REPORT_DUE", Role.QSO);
        assertRoles("DEPT_ASSESSMENT_DUE", Role.QSO);
        assertRoles("DEPT_ASSESSMENT_RECEIPT", Role.ADMIN, Role.QSO);
        assertRoles("SELF_CHECK_REPORT", Role.ADMIN, Role.QA, Role.QSO);
        assertRoles("FILING_REVIEW", Role.QSO);
        assertRoles("FILING_FIX", Role.MASTER_DATA, Role.QA);
        assertRoles("ANNUAL_REPORT_DUE", Role.MASTER_DATA, Role.QA, Role.QSO);
        assertRoles("CONSISTENCY_REVIEW", Role.QSO);
        assertRoles("CONSISTENCY_DUE", Role.MASTER_DATA, Role.QA, Role.QSO);
        assertRoles("LABEL_MAKER", Role.MASTER_DATA, Role.QA, Role.QSO);
        assertRoles("FG_FACTORY_TEST", Role.MASTER_DATA, Role.QA, Role.QSO);
        assertRoles("VIGILANCE_STAFF", Role.ADMIN, Role.QA, Role.QSO);
        assertRoles("CAUSE_CHECK_MISSING", Role.QA, Role.QSO);
        assertRoles("CAUSE_CHECK_APPROVE", Role.QSO);
        assertRoles("CAUSE_CHECK_REPORT", Role.QA, Role.QSO);
        assertRoles("QSO_REPORT_RECEIPT", Role.ADMIN, Role.QSO);
    }

    private void assertRoles(String kind, Role... expected) {
        assertThat(Role.values()).as(kind).filteredOn(role -> TodoRouting.concerns(kind, Set.of(role), providers))
                .containsExactlyInAnyOrder(expected);
    }
}
