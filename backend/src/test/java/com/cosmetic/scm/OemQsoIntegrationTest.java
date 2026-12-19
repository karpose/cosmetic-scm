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
    }
}
