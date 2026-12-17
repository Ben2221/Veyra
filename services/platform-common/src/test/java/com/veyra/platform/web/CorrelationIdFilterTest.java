package com.veyra.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CorrelationIdFilterTest {

    @Test
    void keepsAValidId() {
        String id = "0197a1c0-0000-7000-8000-000000000100";
        assertThat(CorrelationIdFilter.validOrNew(id)).isEqualTo(id);
    }

    @Test
    void replacesMissingOrUnsafeValues() {
        assertThat(CorrelationIdFilter.validOrNew(null)).hasSize(36);
        assertThat(CorrelationIdFilter.validOrNew("forged\nlog line")).hasSize(36).doesNotContain("forged");
    }
}
