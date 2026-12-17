package com.veyra.order.domain;

import com.veyra.platform.Ids;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "order_lines")
public class OrderLine {

    @Id
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private Order order;
    private int position;
    private String sku;
    private String productName;
    private String variantName;
    private long unitPriceMinor;
    private int quantity;

    protected OrderLine() {
    }

    OrderLine(Order order, int position, Order.Item item) {
        this.id = Ids.next();
        this.order = order;
        this.position = position;
        this.sku = item.sku();
        this.productName = item.productName();
        this.variantName = item.variantName();
        this.unitPriceMinor = item.unitPriceMinor();
        this.quantity = item.quantity();
    }

    public String getSku() {
        return sku;
    }

    public String getProductName() {
        return productName;
    }

    public String getVariantName() {
        return variantName;
    }

    public Money getUnitPrice() {
        return new Money(unitPriceMinor, order.getTotal().currency());
    }

    public int getQuantity() {
        return quantity;
    }
}
