package com.cosmetic.scm.domain;

import java.util.Arrays;
import java.util.List;

/**
 * 质量安全相关的关键环节（检查要点委托生产版第 1 项：注册备案、生产质量管理、产品销售等关键环节要有明确的负责部门和职责）。
 * required 的三项是要点原文点名的，自查第 1 项要求每项都有在用部门负责；其余按企业实际分工登记。
 */
public enum OrgFunction {
    REGISTRATION("注册备案", true),
    QUALITY("生产质量管理", true),
    OEM("委托生产管理", false),
    PURCHASE("物料采购", false),
    STORAGE("贮存和运输", false),
    SALES("产品销售", true),
    ADVERSE("投诉和不良反应监测", false);

    private final String label;
    private final boolean required;

    OrgFunction(String label, boolean required) {
        this.label = label;
        this.required = required;
    }

    public String getLabel() {
        return label;
    }

    public boolean isRequired() {
        return required;
    }

    public static List<OrgFunction> requiredOnes() {
        return Arrays.stream(values()).filter(OrgFunction::isRequired).toList();
    }
}
