package com.cosmetic.scm.domain;

/** 注册、备案为什么注销（《化妆品注册备案管理办法》第三十七条、第四十二条、第五十条） */
public enum FilingCancelKind {
    VOLUNTARY("不再生产，主动注销"),
    REFILE("要重新注册或备案，注销原来的"),
    REVOKED("监管部门撤销注册或取消备案");

    private final String label;

    FilingCancelKind(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
