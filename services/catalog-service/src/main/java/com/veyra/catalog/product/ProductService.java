package com.veyra.catalog.product;

import com.veyra.catalog.category.Category;
import com.veyra.catalog.category.CategoryRepository;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.web.ApiException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ProductService {

    private final ProductRepository products;
    private final CategoryRepository categories;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;
    private final ProductEvents messages;
    private final Availability availability;

    ProductService(ProductRepository products, CategoryRepository categories, AuditLog audit,
            ApplicationEventPublisher events, ProductEvents messages, Availability availability) {
        this.products = products;
        this.categories = categories;
        this.audit = audit;
        this.events = events;
        this.messages = messages;
        this.availability = availability;
    }

    @Transactional(readOnly = true)
    ProductDetail get(UUID id) {
        return describe(load(id));
    }

    @Transactional
    ProductDetail create(UUID actorId, ProductRequest request) {
        Product product = new Product(request.currency());
        apply(product, request);
        products.saveAndFlush(product);
        audit.record(actorId, "PRODUCT_CREATED", product.getId(),
                Map.of("status", product.getStatus(), "prices", product.pricesBySku()));
        messages.created(product);
        return describe(product);
    }

    @Transactional
    ProductDetail update(UUID actorId, UUID id, ProductRequest request) {
        Product product = load(id);
        if (!product.getVersion().equals(request.version())) {
            throw ApiException.conflict("VERSION_CONFLICT",
                    "The product was changed by someone else. Reload it and try again.");
        }
        if (!product.getCurrency().equals(request.currency())) {
            throw ApiException.conflict("CURRENCY_IS_FIXED", "The currency of a product cannot change.");
        }
        Map<String, Object> before = Map.of("status", product.getStatus(), "prices", product.pricesBySku());
        apply(product, request);
        // Flushes now, so that the response and the event carry the new version.
        products.saveAndFlush(product);
        audit.record(actorId, "PRODUCT_UPDATED", id, Map.of("before", before,
                "after", Map.of("status", product.getStatus(), "prices", product.pricesBySku())));
        announceChange(product);
        return describe(product);
    }

    /** Products are never deleted, because past orders refer to them. Repeating the call changes nothing. */
    @Transactional
    void archive(UUID actorId, UUID id) {
        Product product = load(id);
        if (product.getStatus() == ProductStatus.ARCHIVED) {
            return;
        }
        product.changeStatus(ProductStatus.ARCHIVED);
        products.saveAndFlush(product);
        audit.record(actorId, "PRODUCT_ARCHIVED", id, Map.of());
        announceChange(product);
    }

    private void announceChange(Product product) {
        events.publishEvent(new ProductChanged(product.getId()));
        messages.updated(product);
    }

    private ProductDetail describe(Product product) {
        return ProductDetail.from(product, availability.of(product.pricesBySku().keySet()));
    }

    private void apply(Product product, ProductRequest request) {
        Category category = categories.findById(request.categoryId())
                .orElseThrow(() -> ApiException.badRequest("UNKNOWN_CATEGORY", "The category does not exist."));
        List<Product.VariantSpec> specs = request.variants().stream()
                .map(variant -> new Product.VariantSpec(variant.sku(), variant.name().strip(), variant.priceMinor()))
                .toList();
        List<String> taken = products.findSkusUsedByOthers(
                specs.stream().map(Product.VariantSpec::sku).toList(), product.getId());
        if (!taken.isEmpty()) {
            throw ApiException.conflict("SKU_ALREADY_EXISTS", "Already used by another product: " + taken);
        }
        product.describe(category, request.name().strip(), request.description().strip(), request.images().stream()
                .map(image -> new ProductImage(image.url(), image.altText())).toList());
        product.replaceVariants(specs);
        product.changeStatus(request.status());
    }

    private Product load(UUID id) {
        return products.findById(id).orElseThrow(() -> ApiException.notFound("The product"));
    }
}
