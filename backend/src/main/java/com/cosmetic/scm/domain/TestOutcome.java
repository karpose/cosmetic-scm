package com.cosmetic.scm.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum TestOutcome {
    PASS("合格"),
    FAIL("不合格"),
    WAIVED("免于提交");

    private final String label;
}
