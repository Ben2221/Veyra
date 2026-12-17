package com.veyra.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SortParameterTest {

    private static final Map<String, String> COLUMNS = Map.of("price", "p.from_price_minor");

    @Test
    void mapsAllowedFields() {
        assertThat(SortParameter.toOrderBy("price", COLUMNS)).isEqualTo("p.from_price_minor asc");
        assertThat(SortParameter.toOrderBy("price,desc", COLUMNS)).isEqualTo("p.from_price_minor desc");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "secret", "price,", "price,desc,x", "price;drop table products", "price,desc;--"})
    void rejectsEverythingElse(String sort) {
        assertThatThrownBy(() -> SortParameter.toOrderBy(sort, COLUMNS)).isInstanceOf(ApiException.class);
    }
}
