package com.cosmetic.scm.plm;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：合规资料、受控文件签批和确认、标签设计稿和打样。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(20)
@RequiredArgsConstructor
public class PlmReviewTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("COMPLIANCE_STALE", Set.of(Role.QA, Role.QSO)),
            Map.entry("COMPLIANCE_MISSING", Set.of(Role.QA, Role.QSO)),
            Map.entry("DOC_APPROVE", Set.of(Role.QSO)),
            Map.entry("ARTWORK_REVIEW", Set.of(Role.QSO)),
            Map.entry("ARTWORK_STALE", Set.of(Role.QA, Role.QSO)),
            Map.entry("PROOF_SIGN", Set.of(Role.QA, Role.QSO)),
            Map.entry("DOC_ACK", Set.of(Role.QA, Role.QSO)),
            Map.entry("DOC_ASSESS", Set.of(Role.QA, Role.QSO)));

    private final ComplianceService compliance;
    private final DocControlService docControl;
    private final ArtworkService artworkService;
    private final ArtworkProofService artworkProofs;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 配方变了，旧版本的合规资料要重新评估。从没登记过的只算一条总数，上线初期不要刷屏
        long complianceMissing = 0;
        for (com.cosmetic.scm.plm.ComplianceService.ProductStatus p : compliance.statuses()) {
            if ("STALE".equals(p.safety()) || "STALE".equals(p.label())) {
                todos.add(new Todo("COMPLIANCE_STALE", "合规资料要重新评估", "warn", p.fgName(), p.fgCode(), "配方已变为 V" + p.versionNo() + "，安全评估或标签还是旧版本的", "/compliance"));
            } else if (p.versionId() != null && !p.complete()) {
                complianceMissing++;
            }
        }
        if (complianceMissing > 0) {
            todos.add(new Todo("COMPLIANCE_MISSING", "合规资料不全", "info", complianceMissing + " 个成品", "—", "缺已签批的安全评估或标签", "/compliance"));
        }
        for (com.cosmetic.scm.plm.DocControlService.DocRow d : docControl.pendingApproval()) {
            todos.add(new Todo("DOC_APPROVE", "受控文件待签批", "warn", d.title(), d.docCode(), "新版本等待质量安全负责人签批", "/docs"));
        }
        for (com.cosmetic.scm.plm.ArtworkService.ArtworkView a : artworkService.pending()) {
            todos.add(new Todo("ARTWORK_REVIEW", "标签设计稿待评审", "warn", a.pkName(), a.artworkNo(), a.fgName() + "，第 " + a.versionNo() + " 版", "/artworks"));
        }
        for (com.cosmetic.scm.plm.ArtworkService.ArtworkView a : artworkService.stale()) {
            todos.add(new Todo("ARTWORK_STALE", "标签设计稿要重新评审", "warn", a.pkName(), a.artworkNo(), a.fgName() + " 的配方已变，成分表可能要改", "/artworks"));
        }
        for (com.cosmetic.scm.plm.ArtworkProofService.ProofView p : artworkProofs.pending()) {
            todos.add(new Todo("PROOF_SIGN", "包材打样待签样", "warn", p.pkName(), p.proofNo(), p.supplierName() + " 第 " + p.roundNo() + " 次打样，设计稿第 " + p.artworkVersionNo() + " 版", "/artworks"));
        }
        for (com.cosmetic.scm.plm.DocControlService.DocRow d : docControl.ackPending()) {
            todos.add(new Todo("DOC_ACK", d.ackOverdue() ? "受控文件确认已超期" : "受控文件待确认", d.ackOverdue() ? "bad" : "info", d.title(), d.docCode(),
                    "第 " + d.currentRev() + " 版还有 " + d.ackPending() + " 人没确认已读", "/docs"));
        }
        for (com.cosmetic.scm.plm.DocControlService.DocRow d : docControl.assessPending()) {
            todos.add(new Todo("DOC_ASSESS", d.assessOverdue() ? "受控文件考核已超期" : "受控文件待考核", d.assessOverdue() ? "bad" : "info", d.title(), d.docCode(),
                    "第 " + d.currentRev() + " 版还有 " + d.assessPending() + " 人确认了还没考核通过", "/docs"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
