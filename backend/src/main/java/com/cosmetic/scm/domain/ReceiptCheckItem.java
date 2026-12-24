package com.cosmetic.scm.domain;

/** 来料验收的项目。前三项和最后一项来自检查要点（《化妆品生产质量管理规范》第三十条第一款），外包装是收货的通常做法。 */
public enum ReceiptCheckItem {
    DOCS("送货票证", "送货票证齐全，和采购单、实物一致"),
    LABEL("物料标签", "标签上的名称、数量、生产日期或批号，和检验报告、实物、订单一致"),
    CERT("出厂合格证明", "供应商的检验报告或合格证已留存"),
    PACKAGE("外包装", "外包装完好，没有破损、受潮、污染"),
    IMPORT("进口检验检疫证明", "需要检验、检疫的进口原料，相关证明已留存");

    private final String label;
    private final String detail;

    ReceiptCheckItem(String label, String detail) {
        this.label = label;
        this.detail = detail;
    }

    public String getLabel() {
        return label;
    }

    public String getDetail() {
        return detail;
    }
}
