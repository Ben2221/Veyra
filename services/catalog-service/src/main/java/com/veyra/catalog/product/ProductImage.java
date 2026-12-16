package com.veyra.catalog.product;

import jakarta.persistence.Embeddable;

@Embeddable
public record ProductImage(String url, String altText) {
}
