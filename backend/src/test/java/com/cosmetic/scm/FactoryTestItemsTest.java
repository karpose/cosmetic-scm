package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.domain.rules.FactoryTestRule.Status;
import com.cosmetic.scm.quality.FactoryTests;
import com.cosmetic.scm.quality.QualitySpecService;
import com.cosmetic.scm.quality.QualitySpecService.CreateReq;
import com.cosmetic.scm.quality.QualitySpecService.InspectReq;
import com.cosmetic.scm.quality.QualitySpecService.LineReq;
import com.cosmetic.scm.quality.QualitySpecService.ResultReq;
import com.cosmetic.scm.quality.QualitySpecService.SpecView;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** 成品的出厂检验项目：在标准上标出、没标出的提醒、上市放行时核对并记录（检查要点第 13 项）。每个用例回滚。 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:factory-tests;MODE=MySQL;DB_CLOSE_DELAY=-1")
class FactoryTestItemsTest extends LabelReleaseFixture {

    private static final String SERUM = "FG-SER-001";

    @Autowired QualitySpecService specs;
    @Autowired FactoryTests factoryTests;

    private LineReq line(String name, boolean factoryTest) {
        return new LineReq(name, null, null, null, null, "符合规定", false, factoryTest);
    }

    private SpecView submit(String itemCode, LineReq... lines) {
        as("qa1");
        return specs.create(new CreateReq(id("item", itemCode), "测试", List.of(lines), null, null));
    }

    private SpecView effective(LineReq... lines) {
        SpecView s = submit(SERUM, lines);
        as("qso1");
        return specs.approve(s.id(), new QualitySpecService.ApproveReq(PWD));
    }

    private void inspect(SpecView spec) {
        as("qa1");
        specs.record(pending().id(), new InspectReq(time.today(), spec.lines().stream().map(l -> new ResultReq(l.id(), (BigDecimal) null, "正常", true, null)).toList(), null, null, null));
    }

    private FactoryTests.Check batchCheck() {
        em.flush();
        em.clear();
        return specs.panel(pending().id()).factoryTests();
    }

    private FactoryTests.ProductRow row(String code) {
        em.flush();
        em.clear();
        return factoryTests.products().stream().filter(r -> r.itemCode().equals(code)).findFirst().orElseThrow();
    }

    private List<Todo> factoryTodos() {
        em.flush();
        em.clear();
        return dashboard.summary().todos().stream().filter(t -> t.kind().equals("FG_FACTORY_TEST")).toList();
    }

    private String recordedStatus(String batchNo) {
        em.flush();
        return db.queryForObject("select factory_test_status from quality_decision where stage = 'MARKET_RELEASE' and batch_id = (select id from batch where batch_no = ?)", String.class, batchNo);
    }

    private com.cosmetic.scm.qms.GmpEvidenceService.Evidence item13() {
        em.flush();
        em.clear();
        return evidence.evidence(time.today(), time.today()).stream().filter(e -> e.itemNo() == 13).findFirst().orElseThrow();
    }

    @Test
    void onlyFinishedGoodsMarkFactoryTestsAndTheyMustMarkAtLeastOne() {
        assertThatThrownBy(() -> submit(SERUM, line("外观", false))).isInstanceOf(BizException.class).hasMessageContaining("请标出哪些是出厂检验项目");
        assertThatThrownBy(() -> submit("RM-GLY-002", line("外观", true))).isInstanceOf(BizException.class).hasMessageContaining("只有成品的标准");
        // 原料照旧不用标
        assertThat(submit("RM-GLY-002", line("外观", false)).lines()).noneMatch(QualitySpecService.LineView::factoryTest);
        assertThat(submit(SERUM, line("外观", true), line("重金属", false)).lines()).extracting(QualitySpecService.LineView::factoryTest).containsExactly(true, false);
    }

    @Test
    void productsWithoutMarkedTestsAreRemindedUntilANewVersionIsSubmitted() {
        // 精华液没有标准、正在生产和待放行，排在前面单独提醒；面霜待签批的标准已经标好，不提醒
        var serum = row(SERUM);
        assertThat(serum.status()).isEqualTo(Status.NO_SPEC);
        assertThat(serum.todo()).isTrue();
        assertThat(serum.batchNos()).isNotEmpty();
        assertThat(factoryTests.products().get(0).todo()).isTrue();
        var cream = row("FG-CRM-002");
        assertThat(cream.pendingMarked()).isTrue();
        assertThat(cream.todo()).isFalse();
        assertThat(factoryTodos()).anySatisfy(t -> {
            assertThat(t.label()).isEqualTo("成品没有质量标准");
            assertThat(t.toString()).contains(SERUM, "待放行");
        });

        effective(line("外观", true));
        assertThat(row(SERUM).status()).isEqualTo(Status.OK);
        assertThat(row(SERUM).factoryTests()).containsExactly("外观");
        assertThat(factoryTodos()).noneMatch(t -> t.toString().contains(SERUM));

        // V73 以前签批的标准都没有标出
        db.update("update quality_spec_line set factory_test = false");
        assertThat(row(SERUM).status()).isEqualTo(Status.NOT_MARKED);
        assertThat(factoryTodos()).extracting(Todo::label).contains("成品没标出厂检验项目");
        // 修订提交后不再提醒
        submit(SERUM, line("外观", true));
        assertThat(factoryTodos()).noneMatch(t -> t.toString().contains(SERUM));
        // 没有在生产的合成一条，停用的不提醒
        db.update("update quality_spec set status = 'REJECTED'");
        db.update("update batch set status = 'RELEASED' where status = 'PENDING_RELEASE'");
        db.update("update mfg_order set status = 'CANCELLED'");
        assertThat(factoryTodos()).singleElement().satisfies(t -> assertThat(t.label()).isEqualTo("成品出厂检验项目不全"));
        db.update("update item set active = false where item_type = 'FG'");
        assertThat(factoryTodos()).isEmpty();
    }

    @Test
    void releaseComparesTheLastInspectionWithTheCurrentSpecAndRecordsTheResult() {
        assertThat(batchCheck().status()).isEqualTo(Status.NO_SPEC);
        inspect(effective(line("外观", true), line("重金属", false)));
        assertThat(batchCheck().status()).isEqualTo(Status.OK);
        // 检验之后标准换版，新加了出厂检验项目：旧检验照样有效、不拦放行，但提醒缺哪一项
        SpecView v2 = effective(line("外观", true), line("菌落总数", true));
        assertThat(batchCheck().status()).isEqualTo(Status.NOT_TESTED);
        assertThat(batchCheck().missing()).containsExactly("菌落总数");
        String batchNo = release(null).batchNo();
        assertThat(recordedStatus(batchNo)).isEqualTo("NOT_TESTED");
        assertThat(item13().level()).isEqualTo("WARN");
        assertThat(item13().details().toString()).contains(batchNo, "放行时检验记录里缺出厂检验项目");
        assertThat(v2.versionNo()).isEqualTo(2);
    }

    @Test
    void reinspectionWithTheCurrentSpecClearsTheGap() {
        inspect(effective(line("外观", true)));
        inspect(effective(line("外观", true), line("菌落总数", true)));
        assertThat(batchCheck().status()).isEqualTo(Status.OK);
        String batchNo = release(null).batchNo();
        assertThat(recordedStatus(batchNo)).isEqualTo("OK");
        // 这批没有选报告文件，会因此列出；出厂检验项目这一项不再列
        assertThat(item13().details()).noneMatch(x -> x.contains(batchNo) && x.contains("出厂检验项目"));
    }

    @Test
    void releaseWithoutASpecIsStillAllowedButRecorded() {
        assertThat(recordedStatus(release(null).batchNo())).isEqualTo("NO_SPEC");
    }
}
