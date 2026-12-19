package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.Decision;
import com.cosmetic.scm.domain.rules.OemQsoRule.Status;
import com.cosmetic.scm.inventory.InventoryService.BatchView;
import com.cosmetic.scm.oemqso.OemQso;
import com.cosmetic.scm.oemqso.OemQsoService;
import com.cosmetic.scm.qms.GmpEvidenceService;
import com.cosmetic.scm.quality.QualityService;
import com.cosmetic.scm.security.UserRepository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

@Transactional
@WithMockUser(username = "qso1", roles = "QSO")
abstract class OemQsoFixture {
    @Autowired QualityService quality;
    @Autowired OemQsoService records;
    @Autowired DashboardService dashboard;
    @Autowired UserRepository users;
    @Autowired TimeProvider time;
    @Autowired org.springframework.jdbc.core.JdbcTemplate db;

    BatchView pending() {
        return quality.queue().pendingRelease().get(0);
    }

    BatchView release(Long id) {
        return quality.marketRelease(id, new QualityService.ReleaseReq(Decision.RELEASED, "QC-TEST", "已核对",
                true, true, true, true, 6, "A-1", "测试"), users.findByUsername("qso1").orElseThrow());
    }

    void invalidate(Long partner) {
        records.invalidate(partner, records.list(partner).get(0).getId(), new OemQsoService.VoidReq("录入有误"));
    }

    List<String> todos() {
        return dashboard.summary().todos().stream().map(DashboardService.Todo::kind).toList();
    }
}

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:oem-qso;MODE=MySQL;DB_CLOSE_DELAY=-1")
class OemQsoIntegrationTest extends OemQsoFixture {
    @Autowired AuditService audit;
    @Autowired GmpEvidenceService evidence;

    @Test
    void replacementClosesPreviousTermAndRejectsSameOrEarlierStart() {
        var b = pending();
        var partner = b.partnerId();
        var req = new OemQsoService.RegisterReq("新任", time.today(), null);
        records.register(partner, req);
        var rows = records.list(partner);
        assertThat(rows).filteredOn(r -> r.getEffectiveTo() == null).extracting(OemQso::getName).containsExactly("新任");
        assertThat(rows.get(1).getEffectiveTo()).isEqualTo(time.today().minusDays(1));
        assertThat(pending().qsoReview().status()).isEqualTo(Status.OK);
        assertThatThrownBy(() -> records.register(partner, req)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> records.register(partner, new OemQsoService.RegisterReq("更早", time.today().minusDays(1), null)))
                .isInstanceOf(BizException.class);
    }

    @Test
    void missingAppearsThenIsResolvedAndMismatchIsAudited() {
        var b = pending();
        invalidate(b.partnerId());
        assertThat(todos()).contains("OEM_QSO_REVIEW", "OEM_QSO_MISSING");
        records.register(b.partnerId(), new OemQsoService.RegisterReq("另一位", b.mfgDate(), null));
        assertThat(todos()).contains("OEM_QSO_REVIEW").doesNotContain("OEM_QSO_MISSING");
        assertThat(release(b.id()).status()).isEqualTo(BatchStatus.RELEASED);
        assertThat(audit.list(b.batchNo(), 30)).anyMatch(a -> "成品上市放行".equals(a.getAction()) && a.getDetail().contains("MISMATCH"));
        assertThat(todos()).doesNotContain("OEM_QSO_REVIEW");
        assertThat(evidence.evidence(time.today(), time.today())).filteredOn(e -> e.itemNo() == 13)
                .anyMatch(e -> e.details().stream().anyMatch(d -> d.contains(b.batchNo()) && d.contains("不一致")));
    }
}

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {"spring.datasource.url=jdbc:h2:mem:oem-qso-strict;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "scm.oem.require-qso-review-for-release=true"})
class OemQsoStrictTest extends OemQsoFixture {
    @Test
    void noRegistration() {
        var b = pending();
        invalidate(b.partnerId());
        assertThatThrownBy(() -> release(b.id())).isInstanceOf(BizException.class).hasMessageContaining("没有登记");
    }

    @Test
    void differentReviewer() {
        var b = pending();
        records.register(b.partnerId(), new OemQsoService.RegisterReq("另一位", b.mfgDate(), null));
        assertThatThrownBy(() -> release(b.id())).isInstanceOf(BizException.class).hasMessageContaining("不一致");
    }

    @Test
    void matchingDeclaration() {
        var b = pending();
        assertThat(b.qsoReview().status()).isEqualTo(Status.OK);
        assertThat(release(b.id()).status()).isEqualTo(BatchStatus.RELEASED);
        assertThat(db.queryForObject("select oem_qso_status from quality_decision where batch_id = ? and stage = 'MARKET_RELEASE'",
                String.class, b.id())).isEqualTo("OK");
    }

    /** 不用门户、或 V59 以前的申报没有声明：质量部门按纸质记录登记后才能放行，不能卡死。 */
    @Test
    void undeclaredReportIsUnblockedByOfflineRegistration() {
        db.update("update oem_report set qso_reviewed = false, qso_reviewer = null, qso_reviewed_date = null");
        var b = pending();
        String qso = records.list(b.partnerId()).get(0).getName();
        assertThat(b.qsoReview().status()).isEqualTo(Status.NOT_DECLARED);
        assertThatThrownBy(() -> release(b.id())).isInstanceOf(BizException.class).hasMessageContaining("登记线下审核");

        var wrong = records.registerOffline(b.id(), new OemQsoService.OfflineReq("别人", b.mfgDate(), "批生产记录审核页"));
        assertThat(pending().qsoReview().status()).isEqualTo(Status.MISMATCH);
        assertThatThrownBy(() -> records.registerOffline(b.id(), new OemQsoService.OfflineReq(qso, b.mfgDate(), "批生产记录审核页")))
                .isInstanceOf(BizException.class).hasMessageContaining("先作废");
        records.voidOffline(b.id(), wrong.getId(), new OemQsoService.VoidReq("姓名录错"));

        assertThatThrownBy(() -> records.registerOffline(b.id(), new OemQsoService.OfflineReq(qso, b.mfgDate().minusDays(1), "批生产记录审核页")))
                .isInstanceOf(BizException.class).hasMessageContaining("不能早于生产日期");
        var ok = records.registerOffline(b.id(), new OemQsoService.OfflineReq(qso, b.mfgDate(), "批生产记录审核页"));
        var review = pending().qsoReview();
        assertThat(review.status()).isEqualTo(Status.OK);
        assertThat(review.offlineId()).isEqualTo(ok.getId());
        assertThat(review.description()).contains("质量部门按受托厂审核记录登记");

        assertThat(release(b.id()).status()).isEqualTo(BatchStatus.RELEASED);
        assertThat(db.queryForObject("select oem_qso_status from quality_decision where batch_id = ? and stage = 'MARKET_RELEASE'",
                String.class, b.id())).isEqualTo("OK");
        assertThatThrownBy(() -> records.voidOffline(b.id(), ok.getId(), new OemQsoService.VoidReq("放行后")))
                .isInstanceOf(BizException.class).hasMessageContaining("上市放行前");
    }

    @Test
    void offlineRegistrationCannotOverrideFactoryDeclaration() {
        var b = pending();
        assertThatThrownBy(() -> records.registerOffline(b.id(), new OemQsoService.OfflineReq("别人", b.mfgDate(), "批生产记录审核页")))
                .isInstanceOf(BizException.class).hasMessageContaining("不能另行登记");
    }
}
