package com.cosmetic.scm.domain;

/** 运输记录状态：发运后为在途，补录到货签收与途中温度后转为已签收。 */
public enum TransportStatus {
    IN_TRANSIT("在途"),
    DELIVERED("已签收");

    private final String label;

    TransportStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
