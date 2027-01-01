package com.cosmetic.scm.domain;

/** 设备为什么停用：校准不合格的，之后校准合格就恢复；人工停用的（维修等），只能由质量部门启用。 */
public enum EquipmentStopKind {
    CALIBRATION,
    MAINTENANCE,
    MANUAL
}
