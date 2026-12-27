package com.cosmetic.scm.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 统一错误返回：{ "message": "..." } */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    public record ApiError(String message) {
    }

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiError> biz(BizException e) {
        return ResponseEntity.status(e.getStatus()).body(new ApiError(e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> invalid(MethodArgumentNotValidException e) {
        FieldError fe = e.getBindingResult().getFieldError();
        return ResponseEntity.badRequest().body(new ApiError(fe == null ? "提交的数据不完整" : describe(fe)));
    }

    /** 注解里写了中文说明的（如“请选择产品”）直接显示；默认提示（如“不能为空”）要加上是哪一项。不能把 lines[0].qty 这种字段名给用户看。 */
    private static String describe(FieldError fe) {
        boolean custom = fe.contains(jakarta.validation.ConstraintViolation.class)
                && !fe.unwrap(jakarta.validation.ConstraintViolation.class).getMessageTemplate().startsWith("{");
        if (custom) {
            return fe.getDefaultMessage();
        }
        java.util.regex.Matcher row = LINE_FIELD.matcher(fe.getField());
        String prefix = row.find() ? "第 " + (Integer.parseInt(row.group(1)) + 1) + " 行" : "";
        String last = fe.getField().substring(fe.getField().lastIndexOf('.') + 1).replaceAll("\\[\\d+]", "");
        return prefix + FIELD_LABELS.getOrDefault(last, last) + "：" + fe.getDefaultMessage();
    }

    private static final java.util.regex.Pattern LINE_FIELD = java.util.regex.Pattern.compile("\\[(\\d+)]");

    private static final java.util.Map<String, String> FIELD_LABELS = java.util.Map.ofEntries(
            java.util.Map.entry("countedOn", "盘点日期"), java.util.Map.entry("countedQty", "实盘数量"), java.util.Map.entry("counter", "盘点人"), java.util.Map.entry("extraNote", "账上没有的料"), java.util.Map.entry("handledOn", "处理日期"), java.util.Map.entry("methodNote", "销毁方式"), java.util.Map.entry("witness", "见证人"), java.util.Map.entry("toWarehouseId", "退回仓库"), java.util.Map.entry("receivedOn", "到货日期"), java.util.Map.entry("problemNote", "差异说明"), java.util.Map.entry("leftovers", "余料"), java.util.Map.entry("resolution", "处理方式"),
            java.util.Map.entry("systemNote", "质量管理体系评估情况"), java.util.Map.entry("capacityNote", "生产能力评估情况"), java.util.Map.entry("systemResult", "质量管理体系结论"), java.util.Map.entry("capacityResult", "生产能力结论"), java.util.Map.entry("reportFileIds", "出厂检验报告文件"), java.util.Map.entry("recordKeeper", "进货查验记录保存方"), java.util.Map.entry("receiver", "接收人"), java.util.Map.entry("notifiedAt", "通知时间"),
            java.util.Map.entry("spec", "原料规格"), java.util.Map.entry("storageReq", "贮存条件"), java.util.Map.entry("minQty", "每批留样数量"), java.util.Map.entry("qtyBasis", "数量依据"), java.util.Map.entry("keepMonths", "保存月数"), java.util.Map.entry("location", "存放位置"), java.util.Map.entry("retainUntil", "保存期限"), java.util.Map.entry("sealed", "密封和标签"),
            java.util.Map.entry("deliveryNo", "送货单号"), java.util.Map.entry("issueNote", "不符情况"), java.util.Map.entry("receiptNote", "验收不符的处理说明"), java.util.Map.entry("results", "验收结果"),
            java.util.Map.entry("qualityReq", "质量要求"), java.util.Map.entry("basis", "评价依据"), java.util.Map.entry("makerAddress", "生产企业地址"), java.util.Map.entry("supplierId", "供应商"),
            java.util.Map.entry("processSummary", "生产工艺简述"), java.util.Map.entry("usageMethod", "使用方法"), java.util.Map.entry("storageCondition", "贮存条件"), java.util.Map.entry("warnings", "安全警示用语"), java.util.Map.entry("ingredients", "全成分"), java.util.Map.entry("purpose", "使用目的"), java.util.Map.entry("criteria", "指标要求"), java.util.Map.entry("shelfNote", "使用期限说明"), java.util.Map.entry("measures", "质量管理措施"), java.util.Map.entry("remark", "简要说明"),
            java.util.Map.entry("sampleLot", "受检样品批号"), java.util.Map.entry("labName", "机构名称"), java.util.Map.entry("reportNo", "报告编号"), java.util.Map.entry("result", "评价结果"), java.util.Map.entry("shareNote", "近似和等效说明"), java.util.Map.entry("publishedOn", "公布日期"), java.util.Map.entry("ref", "公布位置"), java.util.Map.entry("evals", "评价"), java.util.Map.entry("tests", "检验"), java.util.Map.entry("receivedQty", "入库数量"), java.util.Map.entry("confirmedOn", "回签日期"), java.util.Map.entry("reference", "回签凭证号"), java.util.Map.entry("receivedNote", "差额去向"), java.util.Map.entry("diffNote", "和申报不一致的原因"), java.util.Map.entry("mfgDateNote", "生产日期说明"),
            java.util.Map.entry("oemRetainQty", "本厂留样数量"), java.util.Map.entry("retainWarehouseId", "留样扣减仓库"),
            java.util.Map.entry("unitPrice", "单价"), java.util.Map.entry("soLineId", "出库行"), java.util.Map.entry("taxRate", "税率"), java.util.Map.entry("leadDays", "交货天数"), java.util.Map.entry("validUntil", "报价有效期"), java.util.Map.entry("deadline", "截止日期"), java.util.Map.entry("invoiceNo", "发票号"), java.util.Map.entry("invoiceDate", "发票日期"), java.util.Map.entry("amount", "金额"), java.util.Map.entry("payDate", "付款日期"), java.util.Map.entry("periodTo", "对账截止日期"), java.util.Map.entry("supplierIds", "供应商"), java.util.Map.entry("rfqLineId", "询价行"), java.util.Map.entry("adjustment", "调整金额"), java.util.Map.entry("adjustmentNote", "调整原因"), java.util.Map.entry("referenceNo", "付款凭证号"), java.util.Map.entry("title", "标题"),
            java.util.Map.entry("docCode", "文件编号"), java.util.Map.entry("changeSummary", "修订内容"), java.util.Map.entry("reviewMonths", "复审周期"), java.util.Map.entry("effectiveDate", "生效日期"), java.util.Map.entry("changeType", "变更类型"), java.util.Map.entry("impact", "影响评估"), java.util.Map.entry("risk", "风险等级"), java.util.Map.entry("content", "行动内容"), java.util.Map.entry("owner", "负责人"), java.util.Map.entry("category", "品类"), java.util.Map.entry("targetLaunch", "计划上市日期"), java.util.Map.entry("trialDate", "试制日期"), java.util.Map.entry("summary", "试制情况"), java.util.Map.entry("batchSize", "批量"), java.util.Map.entry("claims", "目标宣称"), java.util.Map.entry("changeNote", "修改原因"), java.util.Map.entry("inspectedDate", "检验日期"), java.util.Map.entry("method", "检验方法"), java.util.Map.entry("condition", "试验条件"), java.util.Map.entry("sampleRef", "样品来源"), java.util.Map.entry("conclusion", "结论"), java.util.Map.entry("supportedMonths", "支持的保质期"), java.util.Map.entry("doneDate", "取样日期"), java.util.Map.entry("inciName", "INCI 名称"), java.util.Map.entry("maxPct", "浓度上限"), java.util.Map.entry("evaluator", "评估人"), java.util.Map.entry("docDate", "日期"), java.util.Map.entry("docType", "资料类型"), java.util.Map.entry("claim", "宣称内容"), java.util.Map.entry("catalog", "类别"), java.util.Map.entry("source", "来源"), java.util.Map.entry("cnName", "中文名"), java.util.Map.entry("casNo", "CAS 号"), java.util.Map.entry("samplingPlan", "取样要求"), java.util.Map.entry("coaMaxStreak", "连续采用供方报告的批数"), java.util.Map.entry("sampleNote", "取样情况"), java.util.Map.entry("coaNo", "供方报告编号"),
            java.util.Map.entry("promisedDate", "交期"), java.util.Map.entry("promiseDate", "承诺交期"), java.util.Map.entry("delayCause", "延期原因"), java.util.Map.entry("shipDate", "发货日期"), java.util.Map.entry("extBatchNo", "批号"),
            java.util.Map.entry("qsoReviewed", "负责人审核声明"), java.util.Map.entry("qsoReviewer", "受托厂审核人"),
            java.util.Map.entry("qsoReviewedDate", "负责人审核日期"), java.util.Map.entry("effectiveFrom", "任职起始日"),
            java.util.Map.entry("reviewer", "受托厂审核人"), java.util.Map.entry("processBasis", "工艺依据"), java.util.Map.entry("reviewedDate", "负责人审核日期"),
            java.util.Map.entry("evidence", "依据的记录"), java.util.Map.entry("makerName", "原料生产商"), java.util.Map.entry("tradeName", "商品名"), java.util.Map.entry("grade", "质量规格"),
            java.util.Map.entry("fileRef", "安全信息文件"), java.util.Map.entry("useLimits", "使用限制"), java.util.Map.entry("components", "组分"), java.util.Map.entry("pct", "含量"),
            java.util.Map.entry("personName", "姓名"), java.util.Map.entry("jobTitle", "职务"), java.util.Map.entry("powers", "授予的权限"),
            java.util.Map.entry("duties", "职责"), java.util.Map.entry("qualification", "资质和履职能力"), java.util.Map.entry("consentOn", "书面同意日期"),
            java.util.Map.entry("signedOn", "签订日期"), java.util.Map.entry("headUsername", "部门负责人"), java.util.Map.entry("staffUsernames", "部门人员"),
            java.util.Map.entry("functions", "负责的环节"),
            java.util.Map.entry("mfgDate", "生产日期"), java.util.Map.entry("poLineId", "采购行"),
            java.util.Map.entry("code", "编码"), java.util.Map.entry("name", "名称"), java.util.Map.entry("username", "账号"),
            java.util.Map.entry("displayName", "姓名"), java.util.Map.entry("password", "密码"), java.util.Map.entry("unit", "单位"),
            java.util.Map.entry("inci", "INCI 名称"), java.util.Map.entry("qty", "数量"), java.util.Map.entry("itemId", "物料"),
            java.util.Map.entry("batchId", "批次"), java.util.Map.entry("itemType", "物料类型"), java.util.Map.entry("kind", "类别"),
            java.util.Map.entry("licenseNo", "资质编号"), java.util.Map.entry("licenseScope", "许可范围"), java.util.Map.entry("contact", "联系人"),
            java.util.Map.entry("address", "地址"), java.util.Map.entry("channel", "渠道"), java.util.Map.entry("filingNo", "备案编号"),
            java.util.Map.entry("shelfMonths", "保质期"), java.util.Map.entry("minShelfPct", "剩余效期接收标准"), java.util.Map.entry("supplyMode", "供料方式"),
            java.util.Map.entry("qtyPer", "单耗"), java.util.Map.entry("contentPct", "含量"), java.util.Map.entry("quotePrice", "试算单价"), java.util.Map.entry("lines", "明细"), java.util.Map.entry("warehouseId", "仓库"),
            java.util.Map.entry("areaId", "生产区域"), java.util.Map.entry("batchRecordNote", "纸质批记录说明"), java.util.Map.entry("moNo", "生产单号"), java.util.Map.entry("prevProduct", "上批产品"), java.util.Map.entry("enabled", "是否打开"), java.util.Map.entry("steps", "工序"), java.util.Map.entry("instruction", "操作要求"), java.util.Map.entry("ipcName", "过程检验项目"), java.util.Map.entry("ipcUnit", "单位"), java.util.Map.entry("cycleMonths", "校准周期（月）"), java.util.Map.entry("nextDue", "下次校准日期"),
            java.util.Map.entry("reason", "原因"), java.util.Map.entry("neededBy", "需要日期"), java.util.Map.entry("note", "说明"), java.util.Map.entry("area", "区域"),
            java.util.Map.entry("level", "等级"), java.util.Map.entry("sourceType", "来源"), java.util.Map.entry("actionType", "措施类型"),
            java.util.Map.entry("disposition", "处置方式"), java.util.Map.entry("decision", "结论"), java.util.Map.entry("filingType", "备案类型"),
            java.util.Map.entry("orderNo", "订单号"), java.util.Map.entry("sku", "SKU"), java.util.Map.entry("platform", "平台"),
            java.util.Map.entry("orders", "订单"), java.util.Map.entry("roles", "角色"), java.util.Map.entry("email", "邮箱"), java.util.Map.entry("severity", "严重程度"),
            java.util.Map.entry("taxId", "税号"), java.util.Map.entry("bankName", "开户银行"), java.util.Map.entry("bankAccount", "银行账号"),
            java.util.Map.entry("defaultCreditDays", "默认账期"), java.util.Map.entry("defaultTaxRate", "默认税率"), java.util.Map.entry("financeCode", "财务客商编码"),
            java.util.Map.entry("assessment", "返工评估"), java.util.Map.entry("plan", "返工方案"), java.util.Map.entry("docNo", "返工控制文件编号"), java.util.Map.entry("handling", "退回后的处理方式"), java.util.Map.entry("reworkDate", "返工日期"), java.util.Map.entry("factoryId", "受托厂"), java.util.Map.entry("moId", "委托单"), java.util.Map.entry("poId", "采购单"), java.util.Map.entry("partnerId", "往来单位"), java.util.Map.entry("terms", "付款约定"), java.util.Map.entry("dueOn", "约定付款日期"), java.util.Map.entry("prepaymentId", "预付款"),
            java.util.Map.entry("licenseType", "证照种类"), java.util.Map.entry("expiresOn", "有效期至"), java.util.Map.entry("issuedOn", "发证日期"));

    /** 地址写错、参数缺失或类型不对是调用方的问题，不是系统错误，不该进错误日志。 */
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<ApiError> noResource(org.springframework.web.servlet.resource.NoResourceFoundException e) {
        return ResponseEntity.status(org.springframework.http.HttpStatus.NOT_FOUND).body(new ApiError("接口不存在"));
    }

    @ExceptionHandler({org.springframework.web.bind.MissingServletRequestParameterException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiError> badParam(Exception e) {
        return ResponseEntity.badRequest().body(new ApiError("请求参数不正确"));
    }

    /** 客户端发错了请求格式，不是系统故障；否则会落到兜底处理，返回 500 和“系统内部错误”。 */
    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiError> badMediaType(Exception e) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).body(new ApiError("提交的数据格式不正确"));
    }

    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> badMethod(Exception e) {
        return ResponseEntity.status(org.springframework.http.HttpStatus.METHOD_NOT_ALLOWED).body(new ApiError("不支持的请求方法"));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> tooLarge(MaxUploadSizeExceededException e) {
        return ResponseEntity.badRequest().body(new ApiError("文件太大，单个附件不能超过 20 MB"));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> unreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(new ApiError("提交的数据格式不正确"));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> denied(AccessDeniedException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("你的角色没有执行此操作的权限"));
    }

    /** 乐观锁冲突、数据库死锁、等锁超时都属于这一类：不是系统故障，重试即可。 */
    @ExceptionHandler(org.springframework.dao.ConcurrencyFailureException.class)
    public ResponseEntity<ApiError> conflict(org.springframework.dao.ConcurrencyFailureException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("数据刚被其他人修改，请刷新后重试"));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> integrity(DataIntegrityViolationException e) {
        log.warn("数据完整性冲突: {}", e.getMostSpecificCause().getMessage());
        String cause = String.valueOf(e.getMostSpecificCause().getMessage());
        if (cause.contains("Data too long") || cause.contains("Out of range") || cause.contains("Data truncation")
                || cause.contains("Value too long") || cause.contains("out of range")) {
            return ResponseEntity.badRequest().body(new ApiError("内容超出了允许的长度或数值范围，请改短或改小后重试"));
        }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("数据冲突，可能是编码或单号重复，请检查后重试"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> other(Exception e) {
        log.error("未处理的异常", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(new ApiError("系统内部错误，请联系管理员"));
    }
}
