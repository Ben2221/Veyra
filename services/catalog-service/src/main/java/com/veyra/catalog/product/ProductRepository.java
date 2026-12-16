package com.veyra.catalog.product;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProductRepository extends JpaRepository<Product, UUID> {

    boolean existsByCategoryId(UUID categoryId);

    @Query("select p.id from Product p where p.category.id = :categoryId")
    List<UUID> findIdsByCategoryId(UUID categoryId);

    @Query("select v.sku from ProductVariant v where v.sku in :skus and v.product.id <> :productId order by v.sku")
    List<String> findSkusUsedByOthers(Collection<String> skus, UUID productId);
}
