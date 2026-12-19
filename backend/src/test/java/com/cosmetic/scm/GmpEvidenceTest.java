package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.qms.GmpEvidenceService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:scm-evidence;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "scm.return.disposition-overdue-days=10"
})
class GmpEvidenceTest {
    @Autowired GmpEvidenceService service;
    @Autowired JdbcTemplate db;
    @Autowired TimeProvider time;
    @Autowired jakarta.persistence.EntityManager entityManager;

    // 先补齐示例库的制度，避免制度缺失掩盖业务核对的真实等级。
    @org.junit.jupiter.api.BeforeEach
    void establishProcedures() {
        db.update("update controlled_doc set procedures = 'RESPONSIBILITY,QSO_DUTY,RETURN,ADVERSE,RECORDS' where doc_code = 'SOP-QA-001'");
        db.update("update doc_revision set status = 'APPROVED', effective_date = ? where doc_id in "
                + "(select id from controlled_doc where doc_code = 'SOP-QA-001')", time.today());
    }

    private GmpEvidenceService.Evidence item(int no, LocalDate day) {
        entityManager.clear();
        return service.evidence(day, day).stream().filter(e -> e.itemNo() == no).findFirst().orElseThrow();
    }

    @Test
    void adverseIncludesLateReportsOnlyAfterDeadline() {
        LocalDate day = time.today().minusDays(60);
        var reports = java.util.stream.IntStream.of(7, 8, 30, 31, 0)
                .mapToObj(days -> new Object[]{"TEST-" + days, day, days < 10 ? "SERIOUS" : "NORMAL",
                        days == 0 ? null : day.plusDays(days), day.atStartOfDay()}).toList();
        db.batchUpdate("""
                    insert into complaint (complaint_no, received_date, channel, item_id, category, severity,
                        description, status, reported_date, created_at)
                    select ?, ?, '热线', min(id), 'ADVERSE', ?, '测试', 'OPEN', ?, ? from item
                    """, reports);
        var result = item(23, day);
        assertThat(result.level()).isEqualTo("WARN");
        assertThat(result.summary()).contains("1 件还没上报", "迟报 2 件");
        assertThat(result.details().toString()).contains("TEST-8：迟报", "TEST-31：迟报").doesNotContain("TEST-7：", "TEST-30：");
        // 只有迟报，没有待报，也应警告。
        db.update("update complaint set received_date = ? where complaint_no = 'TEST-0'", day.minusDays(1));
        assertThat(item(23, day).level()).isEqualTo("WARN");
    }

    @Test
    void returnsCheckReasonAndOnlyPendingLinesBeyondThreshold() {
        LocalDate day = time.today().minusDays(11);
        db.update("update sales_return set return_date = ?, reason = '   '", day);
        var result = item(21, day);
        assertThat(result.level()).isEqualTo("WARN");
        assertThat(result.details().toString()).contains("缺退货原因", "超过 10 天还没处置");
        assertThat(item(21, day.plusDays(1)).summary()).contains("退货 0 单");
        db.update("update sales_return set return_date = ?, reason = '破损'", day.plusDays(1));
        assertThat(item(21, day.plusDays(1)).level()).isEqualTo("OK");
        assertThat(item(21, day.plusDays(1)).summary()).contains("缺退货原因 0 单，逾期未处置 0 行");
        db.update("update sales_return_line set disposition = 'SCRAP'");
        db.update("update sales_return set return_date = ?", day);
        assertThat(item(21, day).summary()).contains("逾期未处置 0 行");
    }

    @Test
    void releasedProductsRequireArtworkEvidenceForLinkedPackaging() {
        LocalDate day = time.today();
        db.update("update label_artwork set pk_item_id = (select id from item where code = 'PK-BTL-001')");
        assertThat(item(14, day).level()).isEqualTo("OK");
        db.update("update label_artwork set status = 'APPROVED'");
        var result = item(14, day);
        assertThat(result.level()).isEqualTo("WARN");
        assertThat(result.details().toString()).contains("成品批次", "包材批次", "无设计稿核对记录");
        assertThat(item(14, day.minusDays(1)).level()).isEqualTo("OK");
        db.update("update batch set artwork_id = (select min(id) from label_artwork) where item_id = (select id from item where code = 'PK-BTL-001')");
        assertThat(item(14, day).level()).isEqualTo("OK");
    }

    @Test
    void organizationChecksActiveInternalRolesAndDutyProcedures() {
        var covered = item(1, time.today());
        assertThat(covered.level()).isEqualTo("OK");
        assertThat(covered.summary()).contains("四类岗位均有在用内部账号");
        assertThat(covered.details().toString()).contains("质量安全责任制", "质量安全负责人履职和协助履职");
        db.update("update app_user set enabled = false where partner_id is null");
        db.update("insert into app_user_role(user_id, role_name) select id, 'SALES' from app_user where username = 'dealer1'");
        var missing = item(1, time.today());
        assertThat(missing.level()).isEqualTo("WARN");
        assertThat(missing.details()).contains("注册备案", "质量", "生产或采购", "销售");
    }

    @Test
    void auditGapsUseDocumentCreationDaysAndExcludeNextMidnight() {
        LocalDate day = time.today().minusYears(2);
        db.update("update sales_order set created_at = ?", day.atStartOfDay());
        String insert = "insert into audit_log(created_at, username, action, money_related) values (?, 'qa1', '测试', false)";
        db.update(insert, day.plusDays(1).atStartOfDay());
        var gap = item(17, day);
        assertThat(gap.level()).isEqualTo("INFO");
        assertThat(gap.summary()).contains("审计日志 0 条", "断档 1 天");
        assertThat(gap.details()).contains(day + "：有业务单据但没有审计日志");
        assertThat(item(17, day.minusDays(1)).summary()).contains("断档 0 天");
        db.update(insert, day.atStartOfDay());
        assertThat(item(17, day).summary()).contains("审计日志 1 条", "断档 0 天");
    }
}
