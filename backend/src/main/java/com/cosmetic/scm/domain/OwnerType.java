package com.cosmetic.scm.domain;

/** 附件挂在哪类单据上 */
public enum OwnerType {
    BATCH("批次"),
    PURCHASE_ORDER("采购单"),
    MFG_ORDER("生产 / 委托单"),
    COMPLAINT("投诉"),
    RECALL("召回"),
    SALES_RETURN("退货单"),
    PARTNER("往来单位"),
    EQUIPMENT("设备"),
    SUPPLIER_STATEMENT("对账单"),
    COMPLIANCE_DOC("合规资料"),
    STABILITY_STUDY("稳定性试验"),
    QUALITY_SPEC("质量标准"),
    NPD_PROJECT("新品项目"),
    DOC_REVISION("受控文件修订"),
    CHANGE_REQUEST("变更"),
    LABEL_ARTWORK("标签设计稿"),
    ARTWORK_PROOF("包材打样"),
    PO_SHIPMENT_LINE("送货通知明细"),
    QSO_APPOINTMENT("质量安全负责人任职"),
    OEM_CONTRACT("委托生产合同"),
    OEM_QSO("受托厂质量安全负责人"),
    OEM_SUPERVISION("受托生产监督"),
    TRANSPORT_RECORD("运输记录"),
    BATCH_CORRECTION("批次更正"),
    RETAIN_SITE("留样地点"),
    LEGAL_REP("法定代表人"),
    LEGAL_REP_PROXY("法定代表人授权委托书"),
    QSO_DELEGATION("协助履职授权"),
    BACKUP_DRILL("备份恢复演练"),
    QSO_REPORT("质量管理体系运行报告"),
    PRODUCT_FILING("注册备案资料"),
    ANNUAL_REPORT("年度报告"),
    HEALTH_CHECK("健康检查"),
    TRAINING_SESSION("培训记录"),
    QSO_EVALUATION("质量安全负责人考核评估"),
    CAUSE_CHECK("有因启动自查"),
    CONSISTENCY_REVIEW("生产一致性审核"),
    DEPT_ASSESSMENT("部门责任制评估"),
    SELF_CHECK("GMP 自查"),
    OEM_CHANGE("受托厂条件变化"),
    RAW_MATERIAL("原料资料"),
    APPROVED_MATERIAL("合格物料供应商名录"),
    OEM_DISPOSAL("受托厂余料处理"),
    SUPPLIER_CONTRACT("采购合同"),
    SUPPLIER_LICENSE("供应商证照"),
    SUPPLIER_CHANGE("供应商条件变化"),
    SUPPLIER_RETURN("退供单"),
    OEM_CHARGE("受托厂扣款"),
    PREPAYMENT("预付款"),
    PURCHASE_FEE("杂费"),
    PURCHASE_REQUEST("采购申请"),
    RFQ("询价单"),
    OEM_FIRST_ARTICLE("委外首件确认"),
    BATCH_RECORD_STEP("批记录工序"),
    INV_DOC("库存作业单"),
    ENV_EXCURSION("温湿度超限"),
    STOCK_CHECK("在库检查");

    private final String label;

    OwnerType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
