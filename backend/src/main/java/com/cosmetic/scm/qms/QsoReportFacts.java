package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.complaint.ComplaintRepository;
import com.cosmetic.scm.domain.CapaStatus;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.ComplaintCategory;
import com.cosmetic.scm.domain.Decision;
import com.cosmetic.scm.domain.QcStage;
import com.cosmetic.scm.domain.SelfCheckStatus;
import com.cosmetic.scm.domain.SupervisionStatus;
import com.cosmetic.scm.oemsupervision.OemSupervisionRepository;
import com.cosmetic.scm.quality.QualityDecisionRepository;
import com.cosmetic.scm.recall.RecallRepository;

import org.springframework.stereotype.Component;

/** 报告期内的质量数据，给报告人参考并随报告存快照。只做计数，不读整表；“目前”指统计时，不是报告期末。 */
@Component
@RequiredArgsConstructor
public class QsoReportFacts {

    private final QualityDecisionRepository decisions;
    private final DeviationRepository deviations;
    private final CapaRepository capas;
    private final ComplaintRepository complaints;
    private final RecallRepository recalls;
    private final OemSupervisionRepository supervisions;
    private final GmpSelfCheckRepository selfChecks;

    public List<String> lines(LocalDate from, LocalDate to) {
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();
        return List.of(
                "成品上市放行 " + decided(QcStage.MARKET_RELEASE, Decision.RELEASED, start, end) + " 次，不放行 "
                        + decided(QcStage.MARKET_RELEASE, Decision.REJECTED, start, end) + " 次；物料检验放行 "
                        + decided(QcStage.MATERIAL_QC, Decision.RELEASED, start, end) + " 次，不放行 "
                        + decided(QcStage.MATERIAL_QC, Decision.REJECTED, start, end) + " 次",
                "偏差发生 " + deviations.countByOccurredDateBetween(from, to) + " 起，目前未关闭 " + deviations.countByStatus(CaseStatus.OPEN) + " 起",
                "CAPA 新增 " + capas.countByCreatedAtGreaterThanEqualAndCreatedAtLessThan(start, end) + " 项，目前未验证 "
                        + capas.countByStatusIn(List.of(CapaStatus.OPEN, CapaStatus.DONE)) + " 项",
                "投诉 " + complaints.countByReceivedDateBetween(from, to) + " 起，其中不良反应 "
                        + complaints.countByCategoryAndReceivedDateBetween(ComplaintCategory.ADVERSE, from, to) + " 起",
                "发起召回 " + recalls.countByOpenedAtGreaterThanEqualAndOpenedAtLessThan(start, end) + " 起，目前进行中 " + recalls.countByStatus(CaseStatus.OPEN) + " 起",
                "受托生产监督 " + supervisions.countBySupervisedOnBetweenAndStatusIn(from, to, List.of(SupervisionStatus.SUBMITTED, SupervisionStatus.CONFIRMED)) + " 次",
                "签批 GMP 自查 " + selfChecks.countByStatusAndApprovedAtGreaterThanEqualAndApprovedAtLessThan(SelfCheckStatus.APPROVED, start, end) + " 份");
    }

    private long decided(QcStage stage, Decision decision, LocalDateTime start, LocalDateTime end) {
        return decisions.countByStageAndDecisionAndSignedAtGreaterThanEqualAndSignedAtLessThan(stage, decision, start, end);
    }
}
