package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.Decision;
import com.cosmetic.scm.domain.LabelCheckItem;
import com.cosmetic.scm.domain.LabelCheckResult;
import com.cosmetic.scm.domain.LabelMakerMark;
import com.cosmetic.scm.domain.rules.LabelMakerRule.Status;
import com.cosmetic.scm.inventory.InventoryService.BatchView;
import com.cosmetic.scm.plm.ArtworkService;
import com.cosmetic.scm.plm.LabelChecks;
import com.cosmetic.scm.qms.GmpEvidenceService;
import com.cosmetic.scm.quality.QualityService;
import com.cosmetic.scm.security.UserRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

/** 成品上市放行时核对标签上的生产企业：用示例的待放行精华液，给它的彩盒补设计稿。每个用例回滚。 */
@Transactional
abstract class LabelReleaseFixture {

    static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired QualityService quality;
    @Autowired ArtworkService artworks;
    @Autowired DashboardService dashboard;
    @Autowired GmpEvidenceService evidence;
    @Autowired UserRepository users;
    @Autowired TimeProvider time;
    @Autowired JdbcTemplate db;
    @Autowired jakarta.persistence.EntityManager em;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    void as(String user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, "x", AuthorityUtils.createAuthorityList("ROLE_QSO")));
    }

    Long id(String table, String code) {
        return db.queryForObject("select id from " + table + " where code = ?", Long.class, code);
    }

    BatchView pending() {
        as("qso1");
        return quality.queue().pendingRelease().get(0);
    }

    LabelChecks.Check check() {
        em.flush();
        em.clear();
        return quality.labelCheck(pending().id()).orElseThrow();
    }

    ArtworkService.MakerReq maker(String code, String hint) {
        return new ArtworkService.MakerReq(id("partner", code), hint);
    }

    /** 彩盒的首版设计稿，除 omit 外都标注，由 QSO 批准。 */
    Long approvedBox(String makerCode, LabelCheckItem... omit) {
        as("qa1");
        Long artworkId = artworks.create(new ArtworkService.CreateReq(id("item", "PK-BOX-002"), id("item", "FG-SER-001"), "首版", null, LabelMakerMark.LISTED,
                List.of(maker(makerCode, null)))).id();
        em.flush();
        db.update("insert into attachment (owner_type, owner_id, file_name, content_type, size_bytes, sha256, storage_key, uploaded_by, uploaded_at) "
                + "values ('LABEL_ARTWORK', ?, 'a.pdf', 'application/pdf', 1, 'x', ?, 'qa1', ?)", artworkId, "test/" + artworkId, time.now());
        as("qso1");
        List<LabelCheckItem> na = List.of(omit);
        artworks.approve(artworkId, new ArtworkService.ApproveReq(Arrays.stream(LabelCheckItem.values())
                .map(i -> new ArtworkService.CheckReq(i, na.contains(i) ? LabelCheckResult.NA : LabelCheckResult.PASS, na.contains(i) ? "标在说明书上" : null)).toList(), PWD));
        em.flush();
        return artworkId;
    }

    /** 当作彩盒批次放行时已经记下这一版。 */
    void recordOnBatches(Long artworkId) {
        db.update("update batch set artwork_id = ? where item_id = ?", artworkId, id("item", "PK-BOX-002"));
    }

    BatchView release(String labelNote) {
        BatchView b = pending();
        return quality.marketRelease(b.id(), new QualityService.ReleaseReq(Decision.RELEASED, "QC-TEST", "已核对", true, true, true, true, 6, "A-1", PWD, null, null, labelNote, null),
                users.findByUsername("qso1").orElseThrow());
    }

    String todos() {
        em.flush();
        em.clear();
        return dashboard.summary().todos().stream().filter(t -> t.kind().equals("LABEL_MAKER")).map(Object::toString).toList().toString();
    }

    GmpEvidenceService.Evidence item14() {
        em.flush();
        em.clear();
        return evidence.evidence(time.today(), time.today()).stream().filter(e -> e.itemNo() == 14).findFirst().orElseThrow();
    }
}

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:label-release;MODE=MySQL;DB_CLOSE_DELAY=-1")
class LabelReleaseCheckTest extends LabelReleaseFixture {

    @Test
    void misprintedManufacturerBlocksReleaseUntilTheRecordIsCorrected() {
        assertThat(check().status()).isEqualTo(Status.NO_ARTWORK);
        assertThat(todos()).isEqualTo("[]");

        Long art = approvedBox("OWN-01");
        // 彩盒批次没有记下设计稿版本：只能按现行版本推断，不拦；同一成品在做的委托单也提醒
        assertThat(check().status()).isEqualTo(Status.UNCERTAIN);
        assertThat(check().blocking()).isFalse();
        assertThat(todos()).contains("标签标注的生产企业与生产单不一致").contains("待放行批次的标签生产企业要核对");

        recordOnBatches(art);
        assertThat(check().blocking()).isTrue();
        assertThat(check().description()).contains("没有这批的实际生产方").contains("自有工厂");
        assertThatThrownBy(() -> release("我看过了")).isInstanceOf(BizException.class).hasMessageContaining("不能上市放行");

        // 更正登记：和审核结果矛盾的不行，写原因、留前后值
        assertThatThrownBy(() -> artworks.declareMakers(art, new ArtworkService.MakersReq(LabelMakerMark.NONE, null, "x", PWD))).isInstanceOf(BizException.class)
                .hasMessageContaining("审核结果不一致");
        artworks.declareMakers(art, new ArtworkService.MakersReq(LabelMakerMark.LISTED, List.of(maker("OEM-A3", "批号以 A3 开头"), maker("OWN-01", "批号以 OW 开头")), "登记时漏选", PWD));
        em.flush();
        assertThat(db.queryForObject("select count(*) from audit_log where action = '登记标签标注的生产企业' and detail like '%自有工厂（示例） → 禾川生物%'", Long.class)).isEqualTo(1);
        assertThat(check().status()).isEqualTo(Status.OK);
        assertThat(todos()).isEqualTo("[]");

        BatchView b = pending();
        assertThat(release(null).status()).isEqualTo(BatchStatus.RELEASED);
        em.flush();
        assertThat(db.queryForObject("select label_status from quality_decision where batch_id = ? and stage = 'MARKET_RELEASE'", String.class, b.id())).isEqualTo("OK");
        assertThat(item14().details().toString()).doesNotContain(b.batchNo());
    }

    @Test
    void changedFactoryDetailsAndContentMissingFromEveryPackageAreShown() {
        Long art = approvedBox("OEM-A3", LabelCheckItem.STANDARD, LabelCheckItem.WARNING);
        recordOnBatches(art);
        assertThat(check().status()).isEqualTo(Status.OK);
        // 警示用语不是每个产品都要有，不列
        assertThat(check().missing()).containsExactly("产品执行的标准编号");
        db.update("update partner set address = '新厂区 8 号' where code = 'OEM-A3'");
        assertThat(check().status()).isEqualTo(Status.CHANGED);
        assertThat(check().description()).contains("新厂区 8 号");

        BatchView b = pending();
        release(null);
        var e = item14();
        assertThat(e.level()).isEqualTo("WARN");
        assertThat(e.details().toString()).contains(b.batchNo()).contains("没有人工核对说明");
    }

    @Test
    void artworksApprovedBeforeTheRegistryNeedADeclaration() {
        Long art = approvedBox("OEM-A3");
        recordOnBatches(art);
        db.update("delete from label_artwork_maker where artwork_id = ?", art);
        db.update("delete from label_artwork_check where artwork_id = ?", art);
        db.update("update label_artwork set maker_mark = null, checklist = 'INGREDIENTS,COMPANY' where id = ?", art);
        assertThat(check().status()).isEqualTo(Status.NOT_DECLARED);
        assertThat(check().missing()).isEmpty();
        assertThat(artworks.listAll().stream().filter(a -> a.id().equals(art)).findFirst().orElseThrow().checked()).containsExactly("全成分表与生效配方一致", "注册人和生产企业信息正确");
        artworks.declareMakers(art, new ArtworkService.MakersReq(LabelMakerMark.LISTED, List.of(maker("OEM-A3", null)), "旧设计稿补登", PWD));
        assertThat(check().status()).isEqualTo(Status.OK);
    }

    @Test
    void makersAreValidated() {
        as("qa1");
        Long pk = id("item", "PK-BOX-002");
        Long fg = id("item", "FG-SER-001");
        assertThatThrownBy(() -> artworks.create(new ArtworkService.CreateReq(pk, fg, "首版", null, LabelMakerMark.LISTED, List.of()))).hasMessageContaining("请选择标签上标注的生产企业");
        assertThatThrownBy(() -> artworks.create(new ArtworkService.CreateReq(pk, fg, "首版", null, LabelMakerMark.NONE, List.of(maker("OEM-A3", null))))).hasMessageContaining("不标注");
        assertThatThrownBy(() -> artworks.create(new ArtworkService.CreateReq(pk, fg, "首版", null, LabelMakerMark.LISTED, List.of(maker("SUP-MP", null))))).hasMessageContaining("不是受托生产企业");
        assertThatThrownBy(() -> artworks.create(new ArtworkService.CreateReq(pk, fg, "首版", null, LabelMakerMark.LISTED, List.of(maker("OEM-A3", null), maker("OWN-01", "OW")))))
                .hasMessageContaining("多家生产企业").hasMessageContaining("禾川");
        assertThatThrownBy(() -> artworks.create(new ArtworkService.CreateReq(pk, fg, "首版", null, LabelMakerMark.LISTED, List.of(maker("OEM-A3", "a"), maker("OEM-A3", "b")))))
                .hasMessageContaining("选了两次");
    }
}

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {"spring.datasource.url=jdbc:h2:mem:label-release-strict;MODE=MySQL;DB_CLOSE_DELAY=-1", "scm.label.require-check-for-release=true"})
class LabelReleaseStrictTest extends LabelReleaseFixture {

    @Test
    void unclearLabelNeedsAManualCheckNote() {
        assertThatThrownBy(() -> release(" ")).isInstanceOf(BizException.class).hasMessageContaining("人工核对说明");
        BatchView b = pending();
        assertThat(release("看过彩盒实物，标注禾川生物").status()).isEqualTo(BatchStatus.RELEASED);
        assertThat(item14().details().toString()).contains(b.batchNo()).contains("人工核对：看过彩盒实物");
    }
}
