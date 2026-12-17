package com.veyra.catalog.category;

import com.veyra.catalog.product.ProductChanged;
import com.veyra.catalog.product.ProductRepository;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.web.ApiException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class CategoryService {

    private final CategoryRepository categories;
    private final ProductRepository products;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;

    CategoryService(CategoryRepository categories, ProductRepository products, AuditLog audit,
            ApplicationEventPublisher events) {
        this.categories = categories;
        this.products = products;
        this.audit = audit;
        this.events = events;
    }

    @Transactional(readOnly = true)
    List<CategoryResponse> list() {
        return categories.findAllByOrderByName().stream().map(CategoryResponse::from).toList();
    }

    @Transactional
    CategoryResponse create(UUID actorId, String name, String slug) {
        requireFreeSlug(slug, null);
        Category category = categories.save(new Category(name, slug));
        audit.record(actorId, "CATEGORY_CREATED", category.getId(), Map.of("name", name, "slug", slug));
        return CategoryResponse.from(category);
    }

    @Transactional
    CategoryResponse update(UUID actorId, UUID id, String name, String slug) {
        Category category = get(id);
        requireFreeSlug(slug, id);
        audit.record(actorId, "CATEGORY_UPDATED", id, Map.of(
                "before", Map.of("name", category.getName(), "slug", category.getSlug()),
                "after", Map.of("name", name, "slug", slug)));
        category.change(name, slug);
        // Cached products contain the category name.
        products.findIdsByCategoryId(id).forEach(productId -> events.publishEvent(new ProductChanged(productId)));
        return CategoryResponse.from(category);
    }

    @Transactional
    void delete(UUID actorId, UUID id) {
        Category category = get(id);
        if (products.existsByCategoryId(id)) {
            throw ApiException.conflict("CATEGORY_IN_USE", "Move its products to another category first.");
        }
        categories.delete(category);
        audit.record(actorId, "CATEGORY_DELETED", id, Map.of("slug", category.getSlug()));
    }

    private Category get(UUID id) {
        return categories.findById(id).orElseThrow(() -> ApiException.notFound("The category"));
    }

    private void requireFreeSlug(String slug, UUID allowedId) {
        categories.findBySlug(slug).filter(other -> !other.getId().equals(allowedId)).ifPresent(other -> {
            throw ApiException.conflict("SLUG_ALREADY_EXISTS", "Another category uses this slug.");
        });
    }
}
