package com.veyra.cart;

import com.veyra.platform.Ids;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/** One Redis hash per customer. Each change is a script, because it checks and writes in one step. */
@Repository
class CartStore {

    static final int MAX_ITEMS = 50;
    static final int MAX_QUANTITY = 99;

    enum Outcome { DONE, NOT_IN_CART, CART_FULL, QUANTITY_LIMIT, CURRENCY_MISMATCH }

    private static final String PREFIX = "cart:v1:";
    private static final String ITEM = "item:";
    private static final RedisScript<String> ADD_ITEM = script("add-item");
    private static final RedisScript<String> SET_QUANTITY = script("set-quantity");
    private static final RedisScript<String> REMOVE_ITEM = script("remove-item");
    private static final RedisScript<String> DELETE_CART = script("delete-cart");

    private final StringRedisTemplate redis;
    private final String lifetimeSeconds;

    CartStore(StringRedisTemplate redis, @Value("${veyra.cart.lifetime}") Duration lifetime) {
        this.redis = redis;
        this.lifetimeSeconds = Long.toString(lifetime.toSeconds());
    }

    Optional<StoredCart> find(UUID customerId) {
        Map<String, String> fields = redis.<String, String>opsForHash().entries(key(customerId));
        if (fields.isEmpty()) {
            return Optional.empty();
        }
        List<StoredCart.Item> items = fields.entrySet().stream()
                .filter(field -> field.getKey().startsWith(ITEM))
                .map(field -> parse(field.getKey().substring(ITEM.length()), field.getValue()))
                .sorted(Comparator.comparingLong(StoredCart.Item::addedAt).thenComparing(StoredCart.Item::sku))
                .toList();
        return Optional.of(new StoredCart(UUID.fromString(fields.get("id")), fields.get("currency"), items));
    }

    Outcome add(UUID customerId, String sku, int quantity, Money price) {
        return run(ADD_ITEM, customerId, sku, Integer.toString(quantity), Long.toString(price.amountMinor()),
                price.currency(), Long.toString(System.currentTimeMillis()), Ids.next().toString(),
                Integer.toString(MAX_ITEMS), Integer.toString(MAX_QUANTITY), lifetimeSeconds);
    }

    Outcome setQuantity(UUID customerId, String sku, int quantity, Money price) {
        return run(SET_QUANTITY, customerId, sku, Integer.toString(quantity), Long.toString(price.amountMinor()),
                lifetimeSeconds);
    }

    void remove(UUID customerId, String sku) {
        run(REMOVE_ITEM, customerId, sku, lifetimeSeconds);
    }

    /** Does nothing if the customer has a different cart by now. */
    void delete(UUID customerId, UUID cartId) {
        run(DELETE_CART, customerId, cartId.toString());
    }

    private Outcome run(RedisScript<String> script, UUID customerId, String... arguments) {
        return Outcome.valueOf(redis.execute(script, List.of(key(customerId)), (Object[]) arguments));
    }

    private static StoredCart.Item parse(String sku, String value) {
        String[] parts = value.split(" ");
        return new StoredCart.Item(sku, Integer.parseInt(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]));
    }

    private static String key(UUID customerId) {
        return PREFIX + customerId;
    }

    private static RedisScript<String> script(String name) {
        return RedisScript.of(new ClassPathResource("redis/" + name + ".lua"), String.class);
    }
}
