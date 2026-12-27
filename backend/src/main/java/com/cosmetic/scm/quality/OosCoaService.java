package com.cosmetic.scm.quality;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.DeviationArea;
import com.cosmetic.scm.domain.DeviationLevel;
import com.cosmetic.scm.domain.InspectionStatus;
import com.cosmetic.scm.domain.QsoDuty;
import com.cosmetic.scm.domain.rules.SpecLimit;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * OOS（超标检验结果）实验室调查闭环与成品 COA（出厂检验报告）生成服务。
 */
@Service
@RequiredArgsConstructor
public class OosCoaService {

    private final OosInvestigationRepository oosRepo;
    private final BatchInspectionRepository inspections;
    private final BatchInspectionResultRepository results;
    private final QualitySpecRepository specs;
    private final QualitySpecLineRepository specLines;
    private final QualityDecisionRepository decisions;
    private final BatchRepository batches;
    private final DeviationRepository deviations;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record OpenOosReq(@NotNull(message = "请选择不合格检验记录") Long inspectionId) {
    }

    public record Phase1Req(@NotNull(message = "请明确是否存在实验室误差") Boolean labErrorFound,
                            @NotBlank(message = "请填写实验室排查过程与原因") @Size(max = 1000) String labRootCause,
                            @Size(max = 1000) String retestPlan) {
    }

    public record ApproveRetestReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record Phase2Req(@NotBlank(message = "请填写生产/物料扩大调查原因") @Size(max = 1000) String phase2Cause,
                            @Size(max = 500) String retestResult) {
    }

    public record CloseOosReq(@NotBlank(message = "请填写 OOS 最终判定结论") @Size(max = 1000) String conclusion,
                              @Size(max = 500) String retestResult,
                              @NotBlank(message = "请输入签批密码") String password) {
    }

    public record OosView(Long id, String oosNo, Long inspectionId, String inspectionNo, Long batchId, String batchNo,
                          Long itemId, String itemName, String phase, String phaseLabel, String status, String statusLabel,
                          Boolean labErrorFound, String labRootCause, String retestPlan, String retestApprovedBy,
                          LocalDateTime retestApprovedAt, String retestResult, String phase2Cause, Long deviationId,
                          String deviationNo, String conclusion, String closedBy, LocalDateTime closedAt,
                          String createdBy, LocalDateTime createdAt) {
    }

    public record CoaLine(int lineNo, String name, String method, String limits, String result, String sourceLabel,
                          boolean passed, boolean factoryTest) {
    }

    public record CoaReport(Long batchId, String batchNo, String extBatchNo, String itemCode, String itemName,
                            String filingNo, String netContent, LocalDate mfgDate, LocalDate expDate,
                            String batchStatusLabel, String specNo, int specVersion, String inspectionNo,
                            LocalDate inspectedDate, String inspector, boolean passed, String releasedBy,
                            LocalDateTime releasedAt, List<CoaLine> lines) {
    }

    @Transactional(readOnly = true)
    public List<OosView> listOos() {
        return toViews(oosRepo.findAllByOrderByIdDesc());
    }

    @Transactional
    public OosView openOos(OpenOosReq req) {
        BatchInspection ins = inspections.findById(req.inspectionId())
                .orElseThrow(() -> BizException.notFound("检验记录"));
        if (ins.getStatus() != InspectionStatus.VALID) {
            throw new BizException("作废的检验记录不能发起 OOS 调查");
        }
        if (ins.isPassed()) {
            throw new BizException("检验记录 " + ins.getInspectionNo() + " 结论合格，无需发起 OOS 调查");
        }
        if (oosRepo.existsByInspectionId(ins.getId())) {
            throw new BizException("检验记录 " + ins.getInspectionNo() + " 已存在 OOS 调查记录");
        }
        Batch b = batches.findById(ins.getBatchId()).orElseThrow(() -> BizException.notFound("批次"));
        OosInvestigation o = new OosInvestigation();
        o.setOosNo(docNo.next("OOS", time.today()));
        o.setInspectionId(ins.getId());
        o.setBatchId(b.getId());
        o.setItemId(b.getItemId());
        o.setPhase("PHASE_I");
        o.setStatus("OPEN");
        o.setDeviationId(ins.getDeviationId());
        o.setCreatedBy(currentUser.usernameOrSystem());
        o.setCreatedAt(time.now());
        oosRepo.save(o);
        audit.log("发起 OOS 调查", o.getOosNo(), "批次 " + b.getBatchNo() + "，检验 " + ins.getInspectionNo() + "，进入 Phase I 实验室排查");
        return toViews(List.of(o)).get(0);
    }

    @LocksFirst
    @Transactional
    public OosView submitPhase1(Long id, Phase1Req req) {
        OosInvestigation o = oosRepo.lockById(id).orElseThrow(() -> BizException.notFound("OOS 调查"));
        if (!"OPEN".equals(o.getStatus())) {
            throw new BizException("OOS " + o.getOosNo() + " 当前状态不能提交 Phase I 调查");
        }
        if (Boolean.TRUE.equals(req.labErrorFound()) && (req.retestPlan() == null || req.retestPlan().isBlank())) {
            throw new BizException("判定存在实验室误差并拟复检时，必须填写复检方案（样品来源、复检次数与判定标准）");
        }
        o.setLabErrorFound(req.labErrorFound());
        o.setLabRootCause(req.labRootCause().trim());
        o.setRetestPlan(req.retestPlan() == null || req.retestPlan().isBlank() ? null : req.retestPlan().trim());
        if (Boolean.FALSE.equals(req.labErrorFound())) {
            o.setPhase("PHASE_II");
        }
        oosRepo.save(o);
        audit.log("提交 OOS Phase I 调查", o.getOosNo(),
                Boolean.TRUE.equals(req.labErrorFound()) ? "发现实验室误差，待审批复检方案" : "排除实验室误差，升级 Phase II 生产/物料调查",
                o.getLabRootCause());
        return toViews(List.of(o)).get(0);
    }

    @LocksFirst
    @Transactional
    public OosView approveRetest(Long id, ApproveRetestReq req) {
        OosInvestigation o = oosRepo.lockById(id).orElseThrow(() -> BizException.notFound("OOS 调查"));
        if (!"OPEN".equals(o.getStatus()) || !Boolean.TRUE.equals(o.getLabErrorFound()) || o.getRetestPlan() == null) {
            throw new BizException("OOS " + o.getOosNo() + " 需先完成 Phase I 实验室误差确认并填写复检方案");
        }
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(o.getCreatedBy())) {
            throw new BizException("复检方案审批人不能是 OOS 调查发起人");
        }
        o.setStatus("RETEST_APPROVED");
        o.setRetestApprovedBy(signer.getDisplayName());
        o.setRetestApprovedAt(time.now());
        oosRepo.save(o);
        audit.log("审批 OOS 复检方案", o.getOosNo(), "审批人 " + signer.getDisplayName(), o.getRetestPlan());
        return toViews(List.of(o)).get(0);
    }

    @LocksFirst
    @Transactional
    public OosView submitPhase2(Long id, Phase2Req req) {
        OosInvestigation o = oosRepo.lockById(id).orElseThrow(() -> BizException.notFound("OOS 调查"));
        if ("CLOSED".equals(o.getStatus())) {
            throw new BizException("OOS " + o.getOosNo() + " 已关闭");
        }
        o.setPhase("PHASE_II");
        o.setPhase2Cause(req.phase2Cause().trim());
        if (req.retestResult() != null && !req.retestResult().isBlank()) {
            o.setRetestResult(req.retestResult().trim());
        }
        if (o.getDeviationId() == null) {
            Batch b = batches.findById(o.getBatchId()).orElseThrow();
            Deviation d = new Deviation();
            d.setDeviationNo(docNo.next("DV", time.today()));
            d.setOccurredDate(time.today());
            d.setArea(DeviationArea.QC);
            d.setLevel(DeviationLevel.MAJOR);
            d.setBatchId(b.getId());
            d.setTitle("OOS " + o.getOosNo() + " 扩大调查偏差（批次 " + b.getBatchNo() + "）");
            d.setDescription(o.getPhase2Cause());
            d.setDueDate(time.today().plusDays(15));
            d.setStatus(CaseStatus.OPEN);
            d.setCreatedBy(currentUser.usernameOrSystem());
            d.setCreatedAt(time.now());
            deviations.save(d);
            o.setDeviationId(d.getId());
        }
        oosRepo.save(o);
        audit.log("提交 OOS Phase II 扩大调查", o.getOosNo(), "已关联偏差，原因：" + o.getPhase2Cause());
        return toViews(List.of(o)).get(0);
    }

    @LocksFirst
    @Transactional
    public OosView closeOos(Long id, CloseOosReq req) {
        OosInvestigation o = oosRepo.lockById(id).orElseThrow(() -> BizException.notFound("OOS 调查"));
        if ("CLOSED".equals(o.getStatus())) {
            throw new BizException("OOS " + o.getOosNo() + " 已关闭");
        }
        if (o.getLabErrorFound() == null) {
            throw new BizException("请先完成 Phase I 实验室调查");
        }
        if (Boolean.FALSE.equals(o.getLabErrorFound()) && o.getPhase2Cause() == null) {
            throw new BizException("已升级 Phase II，请先填写生产/物料扩大调查原因");
        }
        AppUser signer = signature.verifyQso(req.password(), QsoDuty.RELEASE);
        if (req.retestResult() != null && !req.retestResult().isBlank()) {
            o.setRetestResult(req.retestResult().trim());
        }
        o.setConclusion(req.conclusion().trim());
        o.setStatus("CLOSED");
        o.setClosedBy(signer.getDisplayName());
        o.setClosedAt(time.now());
        oosRepo.save(o);
        audit.log("关闭 OOS 调查", o.getOosNo(), "签批人 " + signer.getDisplayName(), o.getConclusion());
        return toViews(List.of(o)).get(0);
    }

    /** 基于批次有效检验记录与放行签批生成成品 COA（出厂检验报告）数据，供打印与归档。 */
    @Transactional(readOnly = true)
    public CoaReport coa(Long batchId) {
        Batch b = batches.findById(batchId).orElseThrow(() -> BizException.notFound("批次"));
        Item item = lookup.item(b.getItemId());
        BatchInspection ins = inspections.findFirstByBatchIdAndStatusOrderByIdDesc(b.getId(), InspectionStatus.VALID)
                .orElseThrow(() -> new BizException("批次 " + b.getBatchNo() + " 尚无有效检验记录，无法生成 COA 出厂检验报告"));
        QualitySpec spec = specs.findById(ins.getSpecId()).orElseThrow(() -> BizException.notFound("质量标准"));
        List<QualitySpecLine> sLines = specLines.findBySpecIdOrderByLineNo(spec.getId());
        Map<Long, BatchInspectionResult> resMap = results.findByInspectionIdIn(List.of(ins.getId())).stream()
                .collect(Collectors.toMap(BatchInspectionResult::getSpecLineId, Function.identity(), (x, y) -> x));
        List<CoaLine> coaLines = sLines.stream().sorted(Comparator.comparing(QualitySpecLine::getLineNo)).map(l -> {
            BatchInspectionResult r = resMap.get(l.getId());
            String limits = SpecLimit.text(l.getMinValue(), l.getMaxValue(), l.getUnit());
            if (limits.isEmpty()) {
                limits = l.getCriteria() == null ? "—" : l.getCriteria();
            }
            String shown = "—";
            if (r != null) {
                String num = r.getValueNum() == null ? "" : r.getValueNum().stripTrailingZeros().toPlainString() + (l.getUnit() == null ? "" : " " + l.getUnit());
                String txt = r.getValueText() == null ? "" : r.getValueText();
                shown = (num + (num.isEmpty() || txt.isEmpty() ? "" : " ") + txt).trim();
            }
            return new CoaLine(l.getLineNo(), l.getName(), l.getMethod(), limits, shown,
                    r == null ? "—" : r.getSource().getLabel(), r != null && r.isPassed(), l.isFactoryTest());
        }).toList();
        QualityDecision rel = decisions.findByBatchIdOrderByIdDesc(b.getId()).stream()
                .filter(d -> d.getStage() == com.cosmetic.scm.domain.QcStage.MARKET_RELEASE
                        && d.getDecision() == com.cosmetic.scm.domain.Decision.RELEASED)
                .findFirst().orElse(null);
        String netContent = item.getNetG() == null ? "—" : item.getNetG().stripTrailingZeros().toPlainString() + " g";
        return new CoaReport(b.getId(), b.getBatchNo(), b.getExtBatchNo(), item.getCode(), item.getName(),
                item.getFilingNo(), netContent, b.getMfgDate(), b.getExpDate(), b.getStatus().getLabel(),
                spec.getSpecNo(), spec.getVersionNo(), ins.getInspectionNo(), ins.getInspectedDate(),
                ins.getInspector(), ins.isPassed(), rel == null ? null : rel.getSignedByName(),
                rel == null ? null : rel.getSignedAt(), coaLines);
    }

    private List<OosView> toViews(List<OosInvestigation> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, BatchInspection> insMap = inspections.findAllById(list.stream().map(OosInvestigation::getInspectionId).distinct().toList())
                .stream().collect(Collectors.toMap(BatchInspection::getId, Function.identity()));
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(OosInvestigation::getBatchId).distinct().toList())
                .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, String> devNos = deviations.findAllById(list.stream().map(OosInvestigation::getDeviationId)
                        .filter(java.util.Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(Deviation::getId, Deviation::getDeviationNo));
        return list.stream().map(o -> {
            BatchInspection ins = insMap.get(o.getInspectionId());
            Batch b = bm.get(o.getBatchId());
            Item item = lookup.item(o.getItemId());
            String phaseLabel = "PHASE_II".equals(o.getPhase()) ? "Phase II 生产/物料扩大调查" : "Phase I 实验室排查";
            String statusLabel = switch (o.getStatus()) {
                case "OPEN" -> "调查中";
                case "RETEST_APPROVED" -> "复检已批";
                case "CLOSED" -> "已关闭";
                default -> o.getStatus();
            };
            return new OosView(o.getId(), o.getOosNo(), o.getInspectionId(), ins == null ? null : ins.getInspectionNo(),
                    o.getBatchId(), b == null ? null : b.getBatchNo(), o.getItemId(), item == null ? null : item.getName(),
                    o.getPhase(), phaseLabel, o.getStatus(), statusLabel, o.getLabErrorFound(), o.getLabRootCause(),
                    o.getRetestPlan(), o.getRetestApprovedBy(), o.getRetestApprovedAt(), o.getRetestResult(),
                    o.getPhase2Cause(), o.getDeviationId(), devNos.get(o.getDeviationId()), o.getConclusion(),
                    o.getClosedBy(), o.getClosedAt(), o.getCreatedBy(), o.getCreatedAt());
        }).toList();
    }
}
