package com.veyra.catalog.product;

/** What the public may know about stock. Exact quantities stay internal. */
public enum StockStatus {

    IN_STOCK, LOW_STOCK, OUT_OF_STOCK;

    private static final int LOW = 5;

    static StockStatus of(int available) {
        if (available <= 0) {
            return OUT_OF_STOCK;
        }
        return available <= LOW ? LOW_STOCK : IN_STOCK;
    }
}
