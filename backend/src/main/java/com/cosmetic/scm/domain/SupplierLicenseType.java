package com.cosmetic.scm.domain;

/** 物料供应商的证照。 */
public enum SupplierLicenseType {
    BUSINESS("营业执照"),
    PRODUCTION("生产许可证"),
    TRADE("经营许可证"),
    CERTIFICATE("质量体系认证"),
    AGENCY("代理授权书"),
    IMPORT("进口资料"),
    OTHER("其他");

    private final String label;

    SupplierLicenseType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
