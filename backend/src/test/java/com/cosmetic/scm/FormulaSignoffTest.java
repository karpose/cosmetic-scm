package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.FilingApplyKind;
import com.cosmetic.scm.domain.FilingReviewSubject;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FilingType;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterDtos.BomLineReq;
import com.cosmetic.scm.master.MasterDtos.BomReq;
import com.cosmetic.scm.master.MasterDtos.ItemReq;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.plm.FilingReviews;
import com.cosmetic.scm.plm.FilingService;
import com.cosmetic.scm.plm.FormulaLineRepository;
import com.cosmetic.scm.plm.FormulaService;
import com.cosmetic.scm.plm.FormulaVersionRepository;
import com.cosmetic.scm.plm.ProductFilingRepository;
import com.cosmetic.scm.production.ProductionService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.UserRepository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** 首版配方要签批；备案提交以后配方内容不能再变。 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@WithMockUser(username = "admin", roles = "ADMIN")
class FormulaSignoffTest {

    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired PlmSteps plm;
    @Autowired MasterService master;
    @Autowired FormulaService formulas;
    @Autowired FilingService filings;
    @Autowired ProductionService production;
    @Autowired ItemRepository items;
    @Autowired PartnerRepository partners;
    @Autowired UserRepository users;
    @Autowired FormulaVersionRepository versions;
    @Autowired FormulaLineRepository lines;
    @Autowired ProductFilingRepository filingRepo;
    @Autowired com.cosmetic.scm.plm.FilingChangeRepository filingChanges;
    @Autowired com.cosmetic.scm.common.TimeProvider time;

    private Item fg() {
        int n = SEQ.incrementAndGet();
        return master.createItem(new ItemReq("FG-SGN-" + n, "签批测试 " + n, ItemType.FG, "瓶", null, null, false, 36, "备案-SGN-" + n,
                new BigDecimal("30"), true, null, null));
    }

    private List<BomLineReq> gly(String qty) {
        return List.of(new BomLineReq(item("RM-GLY-002").getId(), new BigDecimal(qty), SupplyMode.BRAND));
    }

    private Item item(String code) {
        return items.findAll().stream().filter(i -> code.equals(i.getCode())).findFirst().orElseThrow();
    }

    private AppUser user(String u) {
        return users.findByUsername(u).orElseThrow();
    }

    private Long pending(Item fg) {
        return versions.findFirstByFgItemIdAndStatus(fg.getId(), FormulaStatus.PENDING).orElseThrow().getId();
    }

    @Test
    void firstFormulaNeedsTheQualityOfficerBeforeItCanBeUsed() {
        Item fg = fg();
        var view = master.saveBom(fg.getId(), new BomReq(gly("0.001")));
        assertThat(view.lines()).isEmpty();
        assertThat(view.firstVersion()).isEqualTo("待签批");
        assertThatThrownBy(() -> master.saveBom(fg.getId(), new BomReq(gly("0.002")))).hasMessageContaining("还没有签批");
        Long factory = partners.findAll().stream().filter(p -> p.getKind() == PartnerKind.OEM).findFirst().orElseThrow().getId();
        assertThatThrownBy(() -> production.create(new ProductionService.CreateMoReq(factory, fg.getId(), BigDecimal.TEN, time.today().plusDays(5))))
                .hasMessageContaining("首版配方");

        Long v = pending(fg);
        assertThatThrownBy(() -> formulas.approve(v, user("admin"))).hasMessageContaining("录入人");
        // 退回后能改，再提交；首版不要求先备案
        formulas.reject(v, new FormulaService.RejectReq("用量不对", "x"), user("qso1"));
        formulas.updateDraft(v, new FormulaService.DraftReq("首版配方录入", gly("0.002")));
        var again = formulas.submit(v);
        assertThat(again.firstVersion()).isTrue();
        assertThat(again.needsFiling()).isFalse();
        assertThat(formulas.approve(v, user("qso1")).approvedBy()).isEqualTo(user("qso1").getDisplayName());
        assertThat(master.bomLines(fg.getId()).get(0).getQtyPer()).isEqualByComparingTo("0.002");
        assertThat(master.getBom(fg.getId()).firstVersion()).isNull();
    }

    @Test
    void firstFormulasCanBeSignedTogetherButChangesCannot() {
        Item a = fg();
        Item b = fg();
        master.saveBom(a.getId(), new BomReq(gly("0.001")));
        master.saveBom(b.getId(), new BomReq(gly("0.001")));
        assertThat(formulas.pendingFirst()).extracting(FormulaService.FirstVersionRow::fgCode).contains(a.getCode(), b.getCode());
        Long change = versions.findFirstByFgItemIdAndStatus(item("FG-SER-001").getId(), FormulaStatus.PENDING).orElseThrow().getId();
        assertThatThrownBy(() -> formulas.approveFirst(List.of(change), user("qso1"))).hasMessageContaining("不是首版");
        assertThatThrownBy(() -> formulas.approveFirst(List.of(pending(a)), user("admin"))).hasMessageContaining(a.getName()).hasMessageContaining("录入人");
        assertThat(formulas.approveFirst(List.of(pending(b), pending(a)), user("qso1"))).isEqualTo(2);
        assertThat(master.bomLines(a.getId())).hasSize(1);
        assertThat(formulas.pendingFirst()).extracting(FormulaService.FirstVersionRow::fgCode).doesNotContain(a.getCode(), b.getCode());
    }

    @Test
    void nameOnlyChangeCannotAuthorizeRawMaterialChange() {
        Item fg = fg();
        master.saveBom(fg.getId(), new BomReq(gly("0.001")));
        plm.approveFirst();
        Long v = formulas.createDraft(fg.getId(), new FormulaService.DraftReq("加量", gly("0.002"))).id();
        formulas.submit(v);
        var nameOnly = new FilingService.FilingReq(fg.getId(), FilingType.GENERAL, FilingApplyKind.CHANGE, v, null,
                List.of(new com.cosmetic.scm.plm.FilingContents.ChangeReq(com.cosmetic.scm.domain.FilingChangeItem.NAME, "仅改名")), null);
        assertThatThrownBy(() -> filings.create(nameOnly)).hasMessageContaining("包含配方");
        Long f = filings.create(new FilingService.FilingReq(fg.getId(), FilingType.GENERAL, FilingApplyKind.CHANGE, v, null,
                FilingSteps.formulaChangeReq(), null)).id();
        plm.attach(OwnerType.PRODUCT_FILING, f);
        var before = SecurityContextHolder.getContext().getAuthentication();
        try {
            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("qso1", null, "ROLE_QSO"));
            filings.review(f, FilingReviews.allPass(FilingReviewSubject.FILING, null, DemoDataLoader.DEMO_PASSWORD));
        } finally {
            SecurityContextHolder.getContext().setAuthentication(before);
        }
        filingChanges.findByFilingIdInOrderById(List.of(f)).get(0).setChangeItem(com.cosmetic.scm.domain.FilingChangeItem.NAME);
        assertThatThrownBy(() -> filings.submit(f, new FilingService.SubmitReq(time.today()))).hasMessageContaining("包含配方");
        // 历史上已错误登记完成的记录，也不能用来签批。
        var historical = filingRepo.findById(f).orElseThrow();
        historical.setStatus(FilingStatus.FILED);
        historical.setFilingNo("历史改名");
        assertThatThrownBy(() -> formulas.approve(v, user("qso1"))).hasMessageContaining("包含配方");
    }

    @Test
    void formulaCannotChangeOnceItsFilingIsSubmitted() {
        Item fg = fg();
        master.saveBom(fg.getId(), new BomReq(gly("0.001")));
        plm.approveFirst();
        Long v = formulas.createDraft(fg.getId(), new FormulaService.DraftReq("加量", gly("0.002"))).id();
        Long f = filings.create(new FilingService.FilingReq(fg.getId(), FilingType.GENERAL, FilingApplyKind.CHANGE, v, null, FilingSteps.formulaChangeReq(), null)).id();
        plm.attach(OwnerType.PRODUCT_FILING, f);
        var before = SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("qso1", null, "ROLE_QSO"));
        filings.review(f, FilingReviews.allPass(FilingReviewSubject.FILING, null, DemoDataLoader.DEMO_PASSWORD));
        SecurityContextHolder.getContext().setAuthentication(before);
        filings.submit(f, new FilingService.SubmitReq(time.today()));

        assertThatThrownBy(() -> formulas.discard(v)).hasMessageContaining("先撤回备案");
        var version = versions.findById(v).orElseThrow();
        version.setStatus(FormulaStatus.DISCARDED);
        assertThatThrownBy(() -> filings.complete(f, new FilingService.CompleteReq("备案-X", time.today(), null))).hasMessageContaining("已作废");
        version.setStatus(FormulaStatus.DRAFT);
        var changed = new FormulaService.DraftReq("再加", gly("0.004"));
        assertThatThrownBy(() -> formulas.updateDraft(v, changed)).hasMessageContaining("撤回");
        // 只改说明可以
        assertThat(formulas.updateDraft(v, new FormulaService.DraftReq("加量，改善肤感", gly("0.002"))).filingLocked()).isTrue();

        // 绕过页面和接口改了内容：登记完成、签批都会核对
        setQty(v, "0.004");
        assertThatThrownBy(() -> filings.complete(f, new FilingService.CompleteReq("备案-X", time.today(), null))).hasMessageContaining("不一致");
        setQty(v, "0.002");
        filings.complete(f, new FilingService.CompleteReq("备案-X", time.today(), null));
        assertThatThrownBy(() -> formulas.updateDraft(v, changed)).hasMessageContaining("作废这个版本");
        formulas.submit(v);
        setQty(v, "0.004");
        assertThatThrownBy(() -> formulas.approve(v, user("qso1"))).hasMessageContaining("备案审核时的不一致");
        setQty(v, "0.002");
        // V69 以前审核的没有摘要，不核对
        assertThat(filingRepo.findByFormulaVersionIdAndStatus(v, FilingStatus.FILED).get(0).getReviewedFormula()).isNotNull();
        assertThat(formulas.approve(v, user("qso1")).status()).isEqualTo(FormulaStatus.EFFECTIVE);
    }

    private void setQty(Long version, String qty) {
        var l = lines.findByVersionIdOrderByLineNo(version).get(0);
        l.setQtyPer(new BigDecimal(qty));
        lines.saveAndFlush(l);
    }
}
