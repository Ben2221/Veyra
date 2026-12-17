package com.veyra.catalog.product;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Caches active products as JSON. Every failure counts as a miss, so the catalogue works
 * without Redis, only slower.
 *
 * <p>A reader that loaded a product just before a change may store it just after the eviction.
 * The short lifetime limits how long such an entry survives. Checkout never uses this cache
 * for prices.
 */
@Component
class ProductCache {

    private static final Logger log = LoggerFactory.getLogger(ProductCache.class);
    /** Raise the number when ProductDetail changes, so that old entries are not read. */
    private static final String PREFIX = "catalog:product:v2:";

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final Duration lifetime;

    ProductCache(StringRedisTemplate redis, JsonMapper json,
            @Value("${veyra.catalog.product-cache-lifetime}") Duration lifetime) {
        this.redis = redis;
        this.json = json;
        this.lifetime = lifetime;
    }

    Optional<ProductDetail> get(UUID id) {
        try {
            String value = redis.opsForValue().get(PREFIX + id);
            return value == null ? Optional.empty() : Optional.of(json.readValue(value, ProductDetail.class));
        } catch (DataAccessException | JacksonException e) {
            log.warn("Product cache read failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    void put(ProductDetail product) {
        try {
            redis.opsForValue().set(PREFIX + product.id(), json.writeValueAsString(product), lifetime);
        } catch (DataAccessException | JacksonException e) {
            log.warn("Product cache write failed: {}", e.getMessage());
        }
    }

    /** Runs after commit. Evicting earlier would let a reader cache the old state again. */
    @TransactionalEventListener
    void evict(ProductChanged change) {
        try {
            redis.delete(PREFIX + change.productId());
        } catch (DataAccessException e) {
            log.warn("Product cache eviction failed: {}", e.getMessage());
        }
    }
}
