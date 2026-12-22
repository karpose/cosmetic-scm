package com.cosmetic.scm.domain;

/** 培训内容类别，按 GMP 第十条：法律知识、专业知识、操作技能。 */
public enum TrainingCategory {
    LAW("法律知识"),
    KNOWLEDGE("专业知识"),
    SKILL("操作技能");

    private final String label;

    TrainingCategory(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
