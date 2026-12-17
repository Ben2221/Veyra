package com.veyra.catalog.product;

import com.veyra.platform.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "product_variants")
public class ProductVariant {

    @Id
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", updatable = false)
    private Product product;
    /** Never changes: stock, carts and orders refer to it. */
    @Column(updatable = false)
    private String sku;
    private String name;
    private long priceMinor;
    private int position;

    protected ProductVariant() {
    }

    ProductVariant(Product product, String sku) {
        this.id = Ids.next();
        this.product = product;
        this.sku = sku;
    }

    void change(String newName, long newPriceMinor, int newPosition) {
        this.name = newName;
        this.priceMinor = newPriceMinor;
        this.position = newPosition;
    }

    public UUID getId() {
        return id;
    }

    public String getSku() {
        return sku;
    }

    public String getName() {
        return name;
    }

    public long getPriceMinor() {
        return priceMinor;
    }

    public int getPosition() {
        return position;
    }
}
