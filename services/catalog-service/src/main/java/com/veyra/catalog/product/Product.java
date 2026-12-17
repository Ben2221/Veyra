package com.veyra.catalog.product;

import com.veyra.catalog.category.Category;
import com.veyra.platform.Ids;
import com.veyra.platform.web.ApiException;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

@Entity
@Table(name = "products")
public class Product {

    /** The desired state of one variant. */
    public record VariantSpec(String sku, String name, long priceMinor) {
    }

    @Id
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id")
    private Category category;
    private String name;
    private String description;
    @Enumerated(EnumType.STRING)
    private ProductStatus status;
    @Column(updatable = false)
    private String currency;
    private long fromPriceMinor;
    @Column(updatable = false)
    private Instant createdAt;
    private Instant updatedAt;
    @Version
    private Long version;

    @OneToMany(mappedBy = "product", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ProductVariant> variants = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "product_images", joinColumns = @JoinColumn(name = "product_id"))
    @OrderColumn(name = "position")
    private List<ProductImage> images = new ArrayList<>();

    protected Product() {
    }

    Product(String currency) {
        this.id = Ids.next();
        this.currency = currency;
        this.status = ProductStatus.DRAFT;
        this.createdAt = Instant.now();
    }

    void describe(Category newCategory, String newName, String newDescription, List<ProductImage> newImages) {
        this.category = newCategory;
        this.name = newName;
        this.description = newDescription;
        this.images.clear();
        this.images.addAll(newImages);
        this.updatedAt = Instant.now();
    }

    void changeStatus(ProductStatus newStatus) {
        if (status != ProductStatus.DRAFT && newStatus == ProductStatus.DRAFT) {
            throw ApiException.conflict("INVALID_PRODUCT_STATUS", "A published product cannot become a draft again.");
        }
        this.status = newStatus;
        this.updatedAt = Instant.now();
    }

    /** Matches by SKU. A SKU that may already be in stock or in a cart cannot be removed. */
    void replaceVariants(List<VariantSpec> specs) {
        Map<String, ProductVariant> existing = new HashMap<>();
        variants.forEach(variant -> existing.put(variant.getSku(), variant));
        Set<String> wanted = specs.stream().map(VariantSpec::sku).collect(Collectors.toSet());
        if (wanted.size() != specs.size()) {
            throw ApiException.badRequest("DUPLICATE_SKU", "Each SKU may appear only once.");
        }
        if (status != ProductStatus.DRAFT && !wanted.containsAll(existing.keySet())) {
            throw ApiException.conflict("VARIANT_IN_USE", "Variants of a published product cannot be removed.");
        }

        variants.removeIf(variant -> !wanted.contains(variant.getSku()));
        for (int position = 0; position < specs.size(); position++) {
            VariantSpec spec = specs.get(position);
            ProductVariant variant = existing.get(spec.sku());
            if (variant == null) {
                variant = new ProductVariant(this, spec.sku());
                variants.add(variant);
            }
            variant.change(spec.name(), spec.priceMinor(), position);
        }
        this.fromPriceMinor = specs.stream().mapToLong(VariantSpec::priceMinor).min().orElseThrow();
        this.updatedAt = Instant.now();
    }

    Map<String, Long> pricesBySku() {
        Map<String, Long> prices = new TreeMap<>();
        variants.forEach(variant -> prices.put(variant.getSku(), variant.getPriceMinor()));
        return prices;
    }

    public UUID getId() {
        return id;
    }

    public Category getCategory() {
        return category;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public ProductStatus getStatus() {
        return status;
    }

    public String getCurrency() {
        return currency;
    }

    public long getFromPriceMinor() {
        return fromPriceMinor;
    }

    public Long getVersion() {
        return version;
    }

    public List<ProductVariant> getVariants() {
        return variants.stream().sorted(Comparator.comparingInt(ProductVariant::getPosition)).toList();
    }

    public List<ProductImage> getImages() {
        return List.copyOf(images);
    }
}
