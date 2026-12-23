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
        db.update("update controlled_doc set procedures = 'RESPONSIBILITY,QSO_DUTY,RETURN,ADVERSE,RECORDS,RELEASE' where doc_code = 'SOP-QA-001'");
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
        var reports = java.util.stream.IntStream.of(15, 16, 30, 31, 0)
                .mapToObj(days -> new Object[]{"TEST-" + days, day, days < 20 ? "SERIOUS" : "NORMAL",
                        days == 0 ? null : day.plusDays(days), day.atStartOfDay()}).toList();
        db.batchUpdate("""
                    insert into complaint (complaint_no, received_date, channel, item_id, category, severity,
                        description, status, reported_date, created_at)
                    select ?, ?, '热线', min(id), 'ADVERSE', ?, '测试', 'OPEN', ?, ? from item
                    """, reports);
        var result = item(23, day);
        assertThat(result.level()).isEqualTo("WARN");
        assertThat(result.summary()).contains("1 件还没上报", "迟报 2 件");
        assertThat(result.details().toString()).contains("TEST-16：迟报", "TEST-31：迟报").doesNotContain("TEST-15：迟报", "TEST-30：迟报")
                // 监测记录和自查报告也核对
                .contains("TEST-15：监测记录缺报告者信息", "TEST-15：严重，还没有启动自查").doesNotContain("TEST-30：严重");
        // 只有迟报，没有待报，也应警告。
        db.update("update complaint set received_date = ? where complaint_no = 'TEST-0'", day.minusDays(1));
        assertThat(item(23, day).level()).isEqualTo("WARN");
    }

    @Test
    void returnsCheckIncludesDisposedLinesAndCountsEachIncompleteLineOnce() {
        LocalDate day = time.today();
        db.update("update sales_return set return_date = ?", day);
        db.update("update sales_return_line set disposition = 'SCRAP', net_content = null");
        // 旧行有当前物料可回退时不误报。
        assertThat(item(21, day).level()).isEqualTo("OK");
        db.update("update item set net_label = null, net_g = null where id in (select item_id from sales_return_line)");
        var missingNet = item(21, day);
        assertThat(missingNet.level()).isEqualTo("WARN");
        assertThat(missingNet.details().toString()).contains("退货行", "缺净含量");
        db.update("update sales_return_line set net_content = '30mL'");
        assertThat(item(21, day).level()).isEqualTo("OK");

        db.update("update partner set name = ' ' where id in (select customer_id from sales_return)");
        db.update("update item set name = ' ' where id in (select item_id from sales_return_line)");
        db.update("update batch set exp_date = null where id in (select batch_id from sales_return_line)");
        db.update("update sales_return_line set qty = 0");
        var result = item(21, day);
        assertThat(result.level()).isEqualTo("WARN");
        assertThat(result.summary()).contains("缺退货原因 0 单，逾期未处置 0 行，缺必填信息 1 行");
        assertThat(result.details().toString()).contains("缺退货单位、产品名称、限期使用日期、数量");
    }

    @Test
    void returnsCheckReasonAndOnlyPendingLinesBeyondThreshold() {
        LocalDate day = time.today().minusDays(11);
        db.update("update sales_return set return_date = ?, reason = '   '", day);
        var result = item(21, day);
        assertThat(result.level()).isEqualTo("WARN");
        assertThat(result.details().toString()).contains("缺退货原因", "超过 10 天还没处置");
        assertThat(result.summary()).contains("缺退货原因 1 单，逾期未处置 1 行，缺必填信息 1 行");
        assertThat(item(21, day.plusDays(1)).summary()).contains("退货 0 单", "缺必填信息 0 行");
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
        // 示例放行时精华液的包材没有设计稿：标签上的生产企业要人工核对，不算问题
        var manual = item(14, day);
        assertThat(manual.level()).isEqualTo("INFO");
        assertThat(manual.details().toString()).contains("没有批准过的标签设计稿，请人工核对");
        // V71 以前的放行没有核对结果，同样只提示
        db.update("update quality_decision set label_status = null");
        assertThat(item(14, day).level()).isEqualTo("INFO");
        db.update("update quality_decision set label_status = 'OK' where stage = 'MARKET_RELEASE'");
        db.update("update label_artwork set pk_item_id = (select id from item where code = 'PK-BTL-001')");
        assertThat(item(14, day).level()).isEqualTo("OK");
        // 包材放行之后才批准的设计稿：放行时无稿可核，不算缺记录
        db.update("update label_artwork set status = 'APPROVED', approved_at = ?", time.now().plusDays(1));
        assertThat(item(14, day).level()).isEqualTo("OK");
        db.update("update label_artwork set approved_at = ?", time.now().minusDays(30));
        var result = item(14, day);
        assertThat(result.level()).isEqualTo("WARN");
        assertThat(result.details().toString()).contains("成品批次", "包材批次", "无设计稿核对记录");
        assertThat(item(14, day.minusDays(1)).level()).isEqualTo("OK");
        // 换版后旧版是“已替代”，放行时它是现行稿，仍要有核对记录
        db.update("update label_artwork set status = 'SUPERSEDED'");
        assertThat(item(14, day).level()).isEqualTo("WARN");
        db.update("update batch set artwork_id = (select min(id) from label_artwork) where item_id = (select id from item where code = 'PK-BTL-001')");
        assertThat(item(14, day).level()).isEqualTo("OK");
        // 期初导入的包材不做设计稿核对
        db.update("update batch set artwork_id = null, source_type = 'OPEN' where item_id = (select id from item where code = 'PK-BTL-001')");
        assertThat(item(14, day).level()).isEqualTo("OK");
    }

    @Test
    void oemQsoReviewUsesStatusRecordedAtRelease() {
        LocalDate day = time.today();
        // 示例的精华液没有质量标准，放行时记下了；这里只看负责人审核，先当作出厂检验项目都核对过
        assertThat(item(13, day).level()).isEqualTo("WARN");
        assertThat(item(13, day).details().toString()).contains("放行时没有生效的质量标准");
        db.update("update quality_decision set factory_test_status = null where stage = 'MARKET_RELEASE'");
        assertThat(item(13, day).level()).isEqualTo("INFO");
        assertThat(item(13, day).details().toString()).contains("放行时系统还没有核对出厂检验项目");
        db.update("update quality_decision set factory_test_status = 'OK' where stage = 'MARKET_RELEASE'");
        assertThat(item(13, day).level()).isEqualTo("OK");
        // 系统记录核对结果之前放行的：只提示人工核对，不算问题
        db.update("update quality_decision set oem_qso_status = null where stage = 'MARKET_RELEASE'");
        var legacy = item(13, day);
        assertThat(legacy.level()).isEqualTo("INFO");
        assertThat(legacy.details().toString()).contains("人工核对").doesNotContain("未声明");
        // 放行时核对不一致的：之后补登任职记录也不改变结论
        db.update("update quality_decision set oem_qso_status = 'MISMATCH' where stage = 'MARKET_RELEASE'");
        var mismatch = item(13, day);
        assertThat(mismatch.level()).isEqualTo("WARN");
        assertThat(mismatch.details().toString()).contains("放行时申报审核人与审核当日在任的受托厂质量安全负责人不一致");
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
        assertThat(missing.details().toString()).contains("注册备案", "质量", "生产或采购", "销售");
    }

    @Test
    void auditGapsUseDocumentCreationDaysAndExcludeNextMidnight() {
        LocalDate day = time.today().minusYears(2);
        db.update("update sales_order set created_at = ?", day.atStartOfDay());
        String insert = "insert into audit_log(created_at, username, action, money_related) values (?, 'qa1', '测试', false)";
        db.update(insert, day.plusDays(1).atStartOfDay());
        var gap = item(17, day);
        assertThat(gap.level()).isEqualTo("WARN");
        assertThat(gap.summary()).contains("审计日志 0 条", "断档 1 天");
        assertThat(gap.details()).contains(day + "：有业务单据但没有审计日志");
        assertThat(item(17, day.minusDays(1)).summary()).contains("断档 0 天");
        // 登录、导出只说明有人用过系统，不能掩盖业务操作没留痕
        String other = "insert into audit_log(created_at, username, action, money_related) values (?, 'qa1', ?, false)";
        db.update(other, day.atStartOfDay().plusHours(9), "登录");
        db.update(other, day.atStartOfDay().plusHours(10), "导出报表");
        assertThat(item(17, day).summary()).contains("审计日志 0 条", "断档 1 天");
        db.update(insert, day.atStartOfDay());
        assertThat(item(17, day).summary()).contains("审计日志 1 条", "断档 0 天");
    }
}
