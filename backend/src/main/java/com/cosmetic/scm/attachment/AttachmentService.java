package com.cosmetic.scm.attachment;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.complaint.ComplaintRepository;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.ShipmentStatus;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.mes.EquipmentRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.purchase.PoShipment;
import com.cosmetic.scm.purchase.PoShipmentLine;
import com.cosmetic.scm.purchase.PoShipmentLineRepository;
import com.cosmetic.scm.purchase.PoShipmentRepository;
import com.cosmetic.scm.purchase.PurchaseOrder;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.recall.RecallRepository;
import com.cosmetic.scm.salesreturn.SalesReturnRepository;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 附件：COA、检验报告、受托厂出厂报告、资质证书、投诉照片等。
 * 只增不删；文件类型按扩展名白名单，并核对文件头和扩展名一致；
 * 上传时记录 SHA-256，下载时重新计算，不一致就拒绝下载（防止文件被替换而记录不知情）。
 */
@Service
@RequiredArgsConstructor
public class AttachmentService {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy/MM");

    /** 允许的扩展名 → 下载时用的 Content-Type */
    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"), Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"),
            Map.entry("png", "image/png"), Map.entry("webp", "image/webp"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("csv", "text/csv"), Map.entry("txt", "text/plain"));

    private final AttachmentRepository attachments;
    private final FileStorage storage;
    private final BatchRepository batches;
    private final PurchaseOrderRepository purchaseOrders;
    private final com.cosmetic.scm.purchase.PoShipmentRepository shipments;
    private final com.cosmetic.scm.purchase.PoShipmentLineRepository shipmentLines;
    private final MfgOrderRepository mfgOrders;
    private final ComplaintRepository complaints;
    private final RecallRepository recalls;
    private final SalesReturnRepository returns;
    private final PartnerRepository partners;
    private final EquipmentRepository equipment;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;
    private final com.cosmetic.scm.security.UserRepository users;
    private final com.cosmetic.scm.settlement.SupplierStatementRepository statements;
    private final com.cosmetic.scm.plm.ComplianceDocRepository complianceDocs;
    private final com.cosmetic.scm.plm.StabilityStudyRepository stabilityStudies;
    private final com.cosmetic.scm.quality.QualitySpecRepository qualitySpecs;
    private final com.cosmetic.scm.plm.NpdProjectRepository npdProjects;
    private final com.cosmetic.scm.plm.DocRevisionRepository docRevisions;
    private final com.cosmetic.scm.plm.ChangeRequestRepository changeRequests;
    private final com.cosmetic.scm.plm.LabelArtworkRepository labelArtworks;
    private final com.cosmetic.scm.plm.ArtworkProofRepository artworkProofs;
    private final com.cosmetic.scm.qms.QsoAppointmentRepository qsoAppointments;
    private final com.cosmetic.scm.oemcontract.OemContractRepository oemContracts;
    private final com.cosmetic.scm.oemqso.OemQsoRepository oemQsos;
    private final com.cosmetic.scm.oemsupervision.OemSupervisionRepository oemSupervisions;
    private final com.cosmetic.scm.transport.TransportRecordRepository transportRecords;
    private final com.cosmetic.scm.batchfix.BatchCorrectionRepository batchCorrections;
    private final com.cosmetic.scm.qms.BackupDrillRepository backupDrills;
    private final com.cosmetic.scm.qms.RetainSiteRepository retainSites;
    private final com.cosmetic.scm.qms.LegalRepRepository legalReps;
    private final com.cosmetic.scm.qms.DeptAssessmentRepository deptAssessments;
    private final com.cosmetic.scm.qms.GmpSelfCheckRepository selfChecks;
    private final com.cosmetic.scm.oemsupervision.OemChangeRepository oemChanges;
    private final com.cosmetic.scm.qms.LegalRepProxyRepository legalRepProxies;
    private final com.cosmetic.scm.qms.QsoDelegationRepository qsoDelegations;
    private final com.cosmetic.scm.qms.QsoReportRepository qsoReports;
    private final com.cosmetic.scm.plm.ProductFilingRepository productFilings;
    private final com.cosmetic.scm.plm.AnnualReportRepository annualReports;
    private final com.cosmetic.scm.qms.QsoEvaluationRepository qsoEvaluations;
    private final com.cosmetic.scm.qms.CauseCheckRepository causeChecks;
    private final com.cosmetic.scm.plm.ConsistencyReviewRepository consistencyReviews;
    private final com.cosmetic.scm.master.RawMaterialProfileRepository rawMaterials;
    private final com.cosmetic.scm.approvedlist.ApprovedMaterialRepository approvedMaterials;
    private final com.cosmetic.scm.supplierfile.SupplierContractRepository supplierContracts;
    private final com.cosmetic.scm.supplierfile.SupplierLicenseRepository supplierLicenses;
    private final com.cosmetic.scm.supplierfile.SupplierChangeRepository supplierChanges;
    private final com.cosmetic.scm.supplierreturn.SupplierReturnRepository supplierReturns;
    private final com.cosmetic.scm.settlement.OemChargeRepository oemCharges;
    private final com.cosmetic.scm.settlement.SupplierPrepaymentRepository prepayments;
    private final com.cosmetic.scm.settlement.PurchaseFeeRepository purchaseFees;
    private final com.cosmetic.scm.production.OemMaterialDisposalRepository oemDisposals;
    private final com.cosmetic.scm.staff.HealthCheckRepository healthChecks;
    private final com.cosmetic.scm.staff.TrainingSessionRepository trainingSessions;
    private final com.cosmetic.scm.purchase.PurchaseRequestRepository purchaseRequests;
    private final com.cosmetic.scm.sourcing.RfqRepository rfqs;
    private final com.cosmetic.scm.sourcing.RfqSupplierRepository rfqSuppliers;
    private final com.cosmetic.scm.production.OemFirstArticleRepository oemFirstArticles;
    private final com.cosmetic.scm.oemcontract.OemContractProductRepository oemContractProducts;
    private final com.cosmetic.scm.mes.BatchRecordStepRepository batchRecordSteps;
    private final com.cosmetic.scm.inventory.InvDocRepository invDocs;
    private final com.cosmetic.scm.storage.EnvExcursionRepository envExcursions;
    private final com.cosmetic.scm.storage.StockCheckRepository stockChecks;

    @Value("${scm.storage.max-file-mb:20}")
    private int maxFileMb;

    public record AttachmentView(Long id, OwnerType ownerType, Long ownerId, String fileName, String contentType,
                                 long sizeBytes, String sha256, String note, String uploadedBy, LocalDateTime uploadedAt) {
    }

    public record Download(String fileName, String contentType, byte[] bytes) {
    }

    @com.cosmetic.scm.common.LocksFirst
    @Transactional
    public AttachmentView uploadForDrill(Long id, MultipartFile file, String note) {
        requireAccess(OwnerType.BACKUP_DRILL);
        var drill = backupDrills.lockById(id).orElseThrow(() -> BizException.notFound("备份恢复演练"));
        if (drill.getVoidedAt() != null) throw new BizException("演练已作废，不能再上传附件");
        return store(OwnerType.BACKUP_DRILL, id, file, note);
    }

    @Transactional
    public AttachmentView upload(OwnerType ownerType, Long ownerId, MultipartFile file, String note) {
        if (ownerType == OwnerType.BACKUP_DRILL) return uploadForDrill(ownerId, file, note);
        requireAccess(ownerType);
        if (!ownerRepo(ownerType).existsById(ownerId)) {
            throw BizException.notFound(ownerType.getLabel());
        }
        return store(ownerType, ownerId, file, note);
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> list(OwnerType ownerType, Long ownerId) {
        return attachments.findByOwnerTypeAndOwnerIdOrderByIdDesc(ownerType, ownerId).stream().map(AttachmentService::view).toList();
    }

    @Transactional(readOnly = true)
    public Download download(Long id) {
        Attachment a = attachments.findById(id).orElseThrow(() -> BizException.notFound("附件"));
        requireAccess(a.getOwnerType());
        return read(a);
    }

    /** 内部接口查附件列表：对账单的发票只给采购和财务。 */
    @Transactional(readOnly = true)
    public List<AttachmentView> listInternal(OwnerType ownerType, Long ownerId) {
        requireAccess(ownerType);
        return list(ownerType, ownerId);
    }

    private void requireAccess(OwnerType ownerType) {
        if ((ownerType == OwnerType.HEALTH_CHECK || ownerType == OwnerType.TRAINING_SESSION)
                && !com.cosmetic.scm.security.Capability.VIEW_STAFF_FILE.granted()) {
            throw new BizException(org.springframework.http.HttpStatus.FORBIDDEN, "从业人员健康和培训档案只有管理员和质量部门能看");
        }
        // 备案资料和安全评估里有完整配方，原料安全信息里有组成，余料处理有发料数量
        if (ownerType == OwnerType.PRODUCT_FILING || ownerType == OwnerType.RAW_MATERIAL || ownerType == OwnerType.COMPLIANCE_DOC
                || ownerType == OwnerType.OEM_DISPOSAL || ownerType == OwnerType.PURCHASE_REQUEST) {
            com.cosmetic.scm.security.FormulaAccess.require();
        }
        if (ownerType == OwnerType.QSO_REPORT || ownerType == OwnerType.QSO_EVALUATION || ownerType == OwnerType.DEPT_ASSESSMENT) {
            com.cosmetic.scm.qms.QsoReportAccess.require(legalReps, legalRepProxies, currentUser.usernameOrSystem(), time.today());
        }
        if (ownerType == OwnerType.BACKUP_DRILL && !com.cosmetic.scm.security.Capability.MANAGE_RECORDS.granted()) {
            throw new BizException(org.springframework.http.HttpStatus.FORBIDDEN, "仅管理员和质量安全负责人可访问演练附件");
        }
        if (ownerType == OwnerType.SUPPLIER_CONTRACT && !com.cosmetic.scm.security.Capability.VIEW_SUPPLIER_CONTRACT_FILE.granted()) {
            throw new BizException(org.springframework.http.HttpStatus.FORBIDDEN, "采购合同扫描件只有采购、财务、管理员和质量部门能看");
        }
        if ((ownerType == OwnerType.SUPPLIER_STATEMENT || ownerType == OwnerType.OEM_CHARGE || ownerType == OwnerType.PREPAYMENT
                || ownerType == OwnerType.PURCHASE_FEE) && !com.cosmetic.scm.security.PriceAccess.allowed()) {
            throw new BizException(org.springframework.http.HttpStatus.FORBIDDEN, "没有权限查看对账单、扣款、预付款和杂费的附件");
        }
    }

    // ---------- 代工厂门户：只能碰委托给本厂的单子 ----------

    @Transactional
    public AttachmentView uploadForOem(Long moId, MultipartFile file, String note) {
        MoStatus status = requireOwnMo(moId).getStatus();
        if (status != MoStatus.PLANNED && status != MoStatus.ISSUED) {
            throw new BizException("这张委托单" + status.getLabel() + "，不能再上传附件；如需补充资料请联系品牌方");
        }
        return store(OwnerType.MFG_ORDER, moId, file, note);
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> listForOem(Long moId) {
        requireOwnMo(moId);
        return list(OwnerType.MFG_ORDER, moId);
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> listForOemArtwork(Long artworkId) {
        requireAuthorizedArtwork(artworkId);
        return list(OwnerType.LABEL_ARTWORK, artworkId);
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> listForOemFirstArticle(Long id) {
        requireOwnFirstArticle(id);
        return list(OwnerType.OEM_FIRST_ARTICLE, id);
    }

    @Transactional
    public AttachmentView uploadForOemFirstArticle(Long id, MultipartFile file, String note) {
        var fa = requireOwnFirstArticle(id);
        if ("APPROVED".equals(fa.getStatus())) {
            throw new BizException("首件确认单已通过审核，不能再上传附件");
        }
        return store(OwnerType.OEM_FIRST_ARTICLE, id, file, note);
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> listForOemChange(Long id) {
        requireOwnChange(id);
        return list(OwnerType.OEM_CHANGE, id);
    }

    @Transactional
    public AttachmentView uploadForOemChange(Long id, MultipartFile file, String note) {
        requireOwnChange(id);
        return store(OwnerType.OEM_CHANGE, id, file, note);
    }

    @Transactional(readOnly = true)
    public Download downloadForOem(Long id) {
        Attachment a = attachments.findById(id).orElseThrow(() -> BizException.notFound("附件"));
        switch (a.getOwnerType()) {
            case MFG_ORDER -> requireOwnMo(a.getOwnerId());
            case LABEL_ARTWORK -> requireAuthorizedArtwork(a.getOwnerId());
            case OEM_FIRST_ARTICLE -> requireOwnFirstArticle(a.getOwnerId());
            case OEM_CHANGE -> requireOwnChange(a.getOwnerId());
            default -> throw BizException.notFound("附件");
        }
        return read(a);
    }

    // ---------- 供应商门户：只碰本单位的采购单和档案，只看本单位账号传的文件 ----------
    // 内部传到采购单、单位上的文件（审核报告等）不给供应商看

    @Transactional
    public AttachmentView uploadForSupplierOrder(Long poId, MultipartFile file, String note) {
        if (requireOwnPo(poId).getStatus() == PoStatus.CANCELLED) {
            throw new BizException("这张采购单已取消，不能上传附件");
        }
        return store(OwnerType.PURCHASE_ORDER, poId, file, note);
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> listForSupplierOrder(Long poId) {
        requireOwnPo(poId);
        return uploadedByMyPartner(list(OwnerType.PURCHASE_ORDER, poId));
    }

    @Transactional
    public AttachmentView uploadForSupplierProfile(MultipartFile file, String note) {
        return store(OwnerType.PARTNER, currentUser.portalPartnerId(), file, note);
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> listForSupplierProfile() {
        return uploadedByMyPartner(list(OwnerType.PARTNER, currentUser.portalPartnerId()));
    }

    @Transactional
    public AttachmentView uploadForSupplierShipmentLine(Long lineId, MultipartFile file, String coaNo, String note) {
        PoShipmentLine line = requireOwnShipmentLine(lineId, true);
        AttachmentView saved = store(OwnerType.PO_SHIPMENT_LINE, lineId, file, note);
        line.setCoaAttachmentId(saved.id());
        if (coaNo != null && !coaNo.isBlank()) {
            String trimmed = coaNo.trim();
            line.setCoaNo(trimmed.length() <= 60 ? trimmed : trimmed.substring(0, 60));
        }
        shipmentLines.save(line);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> listForSupplierShipmentLine(Long lineId) {
        requireOwnShipmentLine(lineId, false);
        return uploadedByMyPartner(list(OwnerType.PO_SHIPMENT_LINE, lineId));
    }

    @Transactional
    public void linkShipmentCoaToBatch(Long attachmentId, Long batchId, String coaNo) {
        Attachment src = attachments.findById(attachmentId).orElse(null);
        if (src == null) {
            return;
        }
        // 附件的存储键唯一，批次副本保留原内容并使用自己的存储键。
        LocalDateTime now = time.now();
        String sourceKey = src.getStorageKey();
        String key = now.format(MONTH) + "/" + UUID.randomUUID() + sourceKey.substring(sourceKey.lastIndexOf('.'));
        storage.write(key, read(src).bytes());

        Attachment copy = new Attachment();
        copy.setOwnerType(OwnerType.BATCH);
        copy.setOwnerId(batchId);
        copy.setFileName(src.getFileName());
        copy.setContentType(src.getContentType());
        copy.setSizeBytes(src.getSizeBytes());
        copy.setSha256(src.getSha256());
        copy.setStorageKey(key);
        copy.setNote(coaNo != null && !coaNo.isBlank() ? "随送货通知自动挂载（COA：" + coaNo + "）" : "随送货通知自动挂载");
        copy.setUploadedBy(src.getUploadedBy());
        copy.setUploadedAt(now);
        attachments.save(copy);
    }

    /** 受邀供应商只读查看品牌方上传的询价资料附件（规格书、图纸等），不含任何报价信息。 */
    @Transactional(readOnly = true)
    public List<AttachmentView> listForSupplierRfq(Long rfqId) {
        if (!rfqSuppliers.existsByRfqIdAndSupplierId(rfqId, currentUser.portalPartnerId())) {
            throw BizException.notFound("询价单");
        }
        return list(OwnerType.RFQ, rfqId);
    }

    @Transactional(readOnly = true)
    public Download downloadForSupplier(Long id) {
        Attachment a = attachments.findById(id).orElseThrow(() -> BizException.notFound("附件"));
        Long mine = currentUser.portalPartnerId();
        if (a.getOwnerType() == OwnerType.RFQ) {
            if (!rfqSuppliers.existsByRfqIdAndSupplierId(a.getOwnerId(), mine)) {
                throw BizException.notFound("附件");
            }
            return read(a);
        }
        boolean ownerIsMine = switch (a.getOwnerType()) {
            case PURCHASE_ORDER -> purchaseOrders.findById(a.getOwnerId()).filter(p -> mine.equals(p.getSupplierId())).isPresent();
            case PARTNER -> mine.equals(a.getOwnerId());
            case SUPPLIER_STATEMENT -> statements.findById(a.getOwnerId()).filter(x -> mine.equals(x.getSupplierId())).isPresent();
            case PO_SHIPMENT_LINE -> shipmentLines.findById(a.getOwnerId())
                    .flatMap(l -> shipments.findById(l.getShipmentId()))
                    .flatMap(s -> purchaseOrders.findById(s.getPoId()))
                    .filter(p -> mine.equals(p.getSupplierId())).isPresent();
            default -> false;
        };
        if (!ownerIsMine || !users.usernamesOfPartner(mine).contains(a.getUploadedBy())) {
            throw BizException.notFound("附件");
        }
        return read(a);
    }

    @Transactional
    public AttachmentView uploadForSupplierStatement(Long id, MultipartFile file, String note) {
        requireOwnStatement(id);
        return store(OwnerType.SUPPLIER_STATEMENT, id, file, note);
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> listForSupplierStatement(Long id) {
        requireOwnStatement(id);
        return uploadedByMyPartner(list(OwnerType.SUPPLIER_STATEMENT, id));
    }

    private void requireOwnStatement(Long id) {
        Long mine = currentUser.portalPartnerId();
        statements.findById(id).filter(x -> mine.equals(x.getSupplierId())).orElseThrow(() -> BizException.notFound("对账单"));
    }

    private List<AttachmentView> uploadedByMyPartner(List<AttachmentView> all) {
        List<String> mine = users.usernamesOfPartner(currentUser.portalPartnerId());
        return all.stream().filter(a -> mine.contains(a.uploadedBy())).toList();
    }

    private PurchaseOrder requireOwnPo(Long poId) {
        Long mine = currentUser.portalPartnerId();
        return purchaseOrders.findById(poId).filter(p -> mine.equals(p.getSupplierId()) && p.visibleToSupplier())
                .orElseThrow(() -> BizException.notFound("采购单"));
    }

    private com.cosmetic.scm.purchase.PoShipmentLine requireOwnShipmentLine(Long lineId, boolean forUpload) {
        var line = shipmentLines.findById(lineId).orElseThrow(() -> BizException.notFound("送货通知明细"));
        var shipment = (forUpload ? shipments.lockById(line.getShipmentId()) : shipments.findById(line.getShipmentId()))
                .orElseThrow(() -> BizException.notFound("送货通知"));
        PurchaseOrder po = requireOwnPo(shipment.getPoId());
        if (forUpload && (po.getStatus() == PoStatus.CANCELLED || shipment.getStatus() == com.cosmetic.scm.domain.ShipmentStatus.CANCELLED)) {
            throw new BizException("送货通知或采购单已取消，不能上传 COA");
        }
        return line;
    }

    // ---------- 内部 ----------

    private AttachmentView store(OwnerType ownerType, Long ownerId, MultipartFile file, String note) {
        if (file == null || file.isEmpty()) {
            throw new BizException("请选择要上传的文件");
        }
        if (file.getSize() > maxFileMb * 1024L * 1024L) {
            throw new BizException("文件超过 " + maxFileMb + " MB，请压缩后再传");
        }
        String name = cleanName(file.getOriginalFilename());
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        String contentType = TYPES.get(ext);
        if (contentType == null) {
            throw new BizException("不支持的文件类型。可上传：PDF、图片（jpg / png / webp）、Excel（xlsx）、Word（docx）、CSV、TXT");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BizException("读取上传文件失败，请重试");
        }
        if (!headerMatches(ext, bytes)) {
            throw new BizException("文件内容和扩展名 ." + ext + " 不符，请确认文件没有被改过扩展名");
        }
        LocalDateTime now = time.now();
        String key = now.format(MONTH) + "/" + UUID.randomUUID() + "." + ext;
        storage.write(key, bytes);

        Attachment a = new Attachment();
        a.setOwnerType(ownerType);
        a.setOwnerId(ownerId);
        a.setFileName(name);
        a.setContentType(contentType);
        a.setSizeBytes(bytes.length);
        a.setSha256(sha256(bytes));
        a.setStorageKey(key);
        a.setNote(note == null || note.isBlank() ? null : note.trim().substring(0, Math.min(note.trim().length(), 200)));
        a.setUploadedBy(currentUser.usernameOrSystem());
        a.setUploadedAt(now);
        attachments.save(a);
        String auditDetail = name + "（" + (bytes.length / 1024) + " KB，SHA-256 "
                + a.getSha256().substring(0, 12) + "…）";
        // 对账单的发票文件名可能带金额，审计里按角色遮盖
        if (ownerType == OwnerType.SUPPLIER_STATEMENT || ownerType == OwnerType.PREPAYMENT || ownerType == OwnerType.PURCHASE_FEE) {
            audit.logMoney("上传附件", ownerType.getLabel() + " #" + ownerId, auditDetail, a.getNote());
        } else {
            audit.log("上传附件", ownerType.getLabel() + " #" + ownerId, auditDetail, a.getNote());
        }
        return view(a);
    }

    private Download read(Attachment a) {
        byte[] bytes;
        try {
            bytes = storage.read(a.getStorageKey());
        } catch (UncheckedIOException e) {
            throw new BizException("附件 " + a.getFileName() + " 的文件读取失败，可能已丢失，请联系管理员从备份恢复");
        }
        if (!sha256(bytes).equals(a.getSha256())) {
            throw new BizException("附件 " + a.getFileName() + " 校验不一致，文件可能已被改动，已拒绝下载，请联系管理员");
        }
        return new Download(a.getFileName(), a.getContentType(), bytes);
    }

    private MfgOrder requireOwnMo(Long moId) {
        Long factoryId = currentUser.portalPartnerId();
        return mfgOrders.findById(moId).filter(m -> m.getMoType() == MoType.OEM && factoryId.equals(m.getFactoryId()) && m.visibleToFactory())
                .orElseThrow(() -> BizException.notFound("委托单"));
    }

    private com.cosmetic.scm.production.OemFirstArticle requireOwnFirstArticle(Long id) {
        Long factoryId = currentUser.portalPartnerId();
        return oemFirstArticles.findById(id).filter(x -> factoryId.equals(x.getFactoryId()))
                .orElseThrow(() -> BizException.notFound("首件确认单"));
    }

    private com.cosmetic.scm.oemsupervision.OemChange requireOwnChange(Long id) {
        Long factoryId = currentUser.portalPartnerId();
        return oemChanges.findById(id).filter(x -> factoryId.equals(x.getFactoryId()))
                .orElseThrow(() -> BizException.notFound("条件变化申报"));
    }

    private void requireAuthorizedArtwork(Long artworkId) {
        Long factoryId = currentUser.portalPartnerId();
        var art = labelArtworks.findById(artworkId)
                .filter(a -> a.getStatus() == com.cosmetic.scm.domain.ArtworkStatus.APPROVED)
                .orElseThrow(() -> BizException.notFound("标签设计稿"));
        java.time.LocalDate today = time.today();
        boolean byOrder = mfgOrders.findByFactoryIdAndMoTypeAndStatusIn(factoryId, MoType.OEM, List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream()
                .anyMatch(m -> m.visibleToFactory() && art.getFgItemId().equals(m.getFgItemId()));
        if (byOrder) {
            return;
        }
        List<Long> activeContractIds = oemContracts.findByFactoryIdInAndStatusIn(List.of(factoryId), List.of(com.cosmetic.scm.domain.ContractStatus.ACTIVE)).stream()
                .filter(c -> c.getValidTo() == null || !today.isAfter(c.getValidTo()))
                .map(com.cosmetic.scm.oemcontract.OemContract::getId)
                .toList();
        boolean byContract = !activeContractIds.isEmpty() && oemContractProducts.findByContractIdIn(activeContractIds).stream()
                .anyMatch(p -> art.getFgItemId().equals(p.getFgItemId()));
        if (!byContract) {
            throw BizException.notFound("标签设计稿");
        }
    }

    private JpaRepository<?, Long> ownerRepo(OwnerType t) {
        return switch (t) {
            case BATCH -> batches;
            case PURCHASE_ORDER -> purchaseOrders;
            case MFG_ORDER -> mfgOrders;
            case COMPLAINT -> complaints;
            case RECALL -> recalls;
            case SALES_RETURN -> returns;
            case PARTNER -> partners;
            case EQUIPMENT -> equipment;
            case SUPPLIER_STATEMENT -> statements;
            case COMPLIANCE_DOC -> complianceDocs;
            case STABILITY_STUDY -> stabilityStudies;
            case QUALITY_SPEC -> qualitySpecs;
            case NPD_PROJECT -> npdProjects;
            case DOC_REVISION -> docRevisions;
            case CHANGE_REQUEST -> changeRequests;
            case LABEL_ARTWORK -> labelArtworks;
            case ARTWORK_PROOF -> artworkProofs;
            case PO_SHIPMENT_LINE -> shipmentLines;
            case QSO_APPOINTMENT -> qsoAppointments;
            case OEM_CONTRACT -> oemContracts;
            case OEM_QSO -> oemQsos;
            case OEM_SUPERVISION -> oemSupervisions;
            case TRANSPORT_RECORD -> transportRecords;
            case BATCH_CORRECTION -> batchCorrections;
            case BACKUP_DRILL -> backupDrills;
            case RETAIN_SITE -> retainSites;
            case LEGAL_REP -> legalReps;
            case LEGAL_REP_PROXY -> legalRepProxies;
            case QSO_DELEGATION -> qsoDelegations;
            case QSO_REPORT -> qsoReports;
            case PRODUCT_FILING -> productFilings;
            case ANNUAL_REPORT -> annualReports;
            case QSO_EVALUATION -> qsoEvaluations;
            case CAUSE_CHECK -> causeChecks;
            case CONSISTENCY_REVIEW -> consistencyReviews;
            case DEPT_ASSESSMENT -> deptAssessments;
            case SELF_CHECK -> selfChecks;
            case OEM_CHANGE -> oemChanges;
            case RAW_MATERIAL -> rawMaterials;
            case APPROVED_MATERIAL -> approvedMaterials;
            case SUPPLIER_CONTRACT -> supplierContracts;
            case SUPPLIER_LICENSE -> supplierLicenses;
            case SUPPLIER_CHANGE -> supplierChanges;
            case SUPPLIER_RETURN -> supplierReturns;
            case OEM_CHARGE -> oemCharges;
            case PREPAYMENT -> prepayments;
            case PURCHASE_FEE -> purchaseFees;
            case OEM_DISPOSAL -> oemDisposals;
            case HEALTH_CHECK -> healthChecks;
            case TRAINING_SESSION -> trainingSessions;
            case PURCHASE_REQUEST -> purchaseRequests;
            case RFQ -> rfqs;
            case OEM_FIRST_ARTICLE -> oemFirstArticles;
            case BATCH_RECORD_STEP -> batchRecordSteps;
            case INV_DOC -> invDocs;
            case ENV_EXCURSION -> envExcursions;
            case STOCK_CHECK -> stockChecks;
        };
    }

    /** 文件头与扩展名一致：二进制格式看魔数，文本格式要求不含空字节。 */
    static boolean headerMatches(String ext, byte[] b) {
        return switch (ext) {
            case "pdf" -> startsWith(b, '%', 'P', 'D', 'F');
            case "png" -> startsWith(b, 0x89, 'P', 'N', 'G');
            case "jpg", "jpeg" -> startsWith(b, 0xFF, 0xD8, 0xFF);
            case "webp" -> startsWith(b, 'R', 'I', 'F', 'F') && b.length > 11 && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
            case "xlsx", "docx" -> startsWith(b, 'P', 'K', 3, 4);
            case "csv", "txt" -> {
                for (int i = 0; i < Math.min(b.length, 8192); i++) {
                    if (b[i] == 0) {
                        yield false;
                    }
                }
                yield true;
            }
            default -> false;
        };
    }

    private static boolean startsWith(byte[] b, int... magic) {
        if (b.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if ((b[i] & 0xFF) != magic[i]) {
                return false;
            }
        }
        return true;
    }

    private static String cleanName(String original) {
        String n = original == null ? "file" : original.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"]", "").trim();
        if (n.isEmpty()) {
            n = "file";
        }
        return n.length() <= 200 ? n : n.substring(n.length() - 200);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static AttachmentView view(Attachment a) {
        return new AttachmentView(a.getId(), a.getOwnerType(), a.getOwnerId(), a.getFileName(), a.getContentType(),
                a.getSizeBytes(), a.getSha256(), a.getNote(), a.getUploadedBy(), a.getUploadedAt());
    }
}
