package com.cosmetic.scm.domain;

/** 这个包材的标签怎么标注生产企业 */
public enum LabelMakerMark {
    LISTED("标注了生产企业"),
    NONE("不标注（标在别的包材上）");

    private final String label;

    LabelMakerMark(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
