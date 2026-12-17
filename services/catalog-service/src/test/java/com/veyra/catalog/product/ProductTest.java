package com.veyra.catalog.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.veyra.platform.web.ApiException;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProductTest {

    private final Product product = new Product("USD");

    @Test
    void lowestVariantPriceBecomesTheListPrice() {
        product.replaceVariants(List.of(variant("A", 500), variant("B", 300)));
        assertThat(product.getFromPriceMinor()).isEqualTo(300);

        product.replaceVariants(List.of(variant("A", 100), variant("B", 300)));
        assertThat(product.getFromPriceMinor()).isEqualTo(100);
    }

    @Test
    void keepsTheIdentityOfAnExistingSku() {
        product.replaceVariants(List.of(variant("A", 500)));
        var id = product.getVariants().getFirst().getId();

        product.replaceVariants(List.of(variant("B", 300), variant("A", 700)));

        assertThat(product.getVariants()).extracting(ProductVariant::getSku).containsExactly("B", "A");
        assertThat(product.getVariants().get(1).getId()).isEqualTo(id);
    }

    @Test
    void onlyDraftsCanLoseVariants() {
        product.replaceVariants(List.of(variant("A", 500), variant("B", 300)));
        product.replaceVariants(List.of(variant("A", 500)));
        assertThat(product.getVariants()).hasSize(1);

        product.changeStatus(ProductStatus.ACTIVE);
        assertThatThrownBy(() -> product.replaceVariants(List.of(variant("C", 500))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("VARIANT_IN_USE"));
    }

    @Test
    void aPublishedProductCannotBecomeADraft() {
        product.changeStatus(ProductStatus.ACTIVE);
        assertThatThrownBy(() -> product.changeStatus(ProductStatus.DRAFT)).isInstanceOf(ApiException.class);
    }

    private static Product.VariantSpec variant(String sku, long price) {
        return new Product.VariantSpec(sku, "Variant " + sku, price);
    }
}
