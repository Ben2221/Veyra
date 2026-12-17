package com.veyra.catalog.product;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StockStatusTest {

    @ParameterizedTest
    @CsvSource({"0, OUT_OF_STOCK", "1, LOW_STOCK", "5, LOW_STOCK", "6, IN_STOCK"})
    void describesQuantities(int available, StockStatus expected) {
        assertThat(StockStatus.of(available)).isEqualTo(expected);
    }
}
