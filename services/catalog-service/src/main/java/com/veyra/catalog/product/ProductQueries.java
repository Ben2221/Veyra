package com.veyra.catalog.product;

import com.veyra.platform.web.PageResponse;
import com.veyra.platform.web.SortParameter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Product lists. Plain SQL, because filters are optional and entities would load far more than a list shows. */
@Repository
class ProductQueries {

    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "name", "p.name",
            "price", "p.from_price_minor",
            "createdAt", "p.created_at");

    /** Every field may be null, meaning no restriction. */
    record Filter(String text, String categorySlug, Long minPrice, Long maxPrice, ProductStatus status) {
    }

    private final JdbcClient jdbc;

    ProductQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @param sort {@code field,direction}, or null for relevance (with text) or newest first (without) */
    @Transactional(readOnly = true)
    PageResponse<ProductSummary> find(Filter filter, String sort, int page, int size) {
        List<String> conditions = new ArrayList<>(List.of("true"));
        Map<String, Object> parameters = new HashMap<>();
        if (filter.status() != null) {
            conditions.add("p.status = :status");
            parameters.put("status", filter.status().name());
        }
        if (filter.categorySlug() != null) {
            conditions.add("c.slug = :category");
            parameters.put("category", filter.categorySlug());
        }
        if (filter.minPrice() != null) {
            conditions.add("p.from_price_minor >= :minPrice");
            parameters.put("minPrice", filter.minPrice());
        }
        if (filter.maxPrice() != null) {
            conditions.add("p.from_price_minor <= :maxPrice");
            parameters.put("maxPrice", filter.maxPrice());
        }
        if (filter.text() != null) {
            conditions.add("""
                    (p.search_vector @@ websearch_to_tsquery('english', :text)
                     or exists (select 1 from product_variants v where v.product_id = p.id and v.sku = :sku))
                    """);
            parameters.put("text", filter.text());
            parameters.put("sku", filter.text().strip().toUpperCase(Locale.ROOT));
        }

        String orderBy;
        if (sort != null) {
            orderBy = SortParameter.toOrderBy(sort, SORT_COLUMNS);
        } else if (filter.text() != null) {
            orderBy = "ts_rank(p.search_vector, websearch_to_tsquery('english', :text)) desc";
        } else {
            orderBy = "p.created_at desc";
        }

        String from = " from products p join categories c on c.id = p.category_id where "
                + String.join(" and ", conditions);
        long total = jdbc.sql("select count(*)" + from).params(parameters).query(Long.class).single();

        parameters.put("limit", size);
        parameters.put("offset", (long) page * size);
        // The ID makes the order complete, so that no product repeats or disappears between pages.
        List<ProductSummary> items = jdbc.sql("""
                select p.id, p.name, p.status, p.currency, p.from_price_minor, c.slug,
                       (select i.url from product_images i where i.product_id = p.id and i.position = 0) as image_url,
                       exists (select 1 from product_variants v join availability_ref a on a.sku = v.sku
                               where v.product_id = p.id and a.available > 0) as in_stock
                """ + from + " order by " + orderBy + ", p.id limit :limit offset :offset")
                .params(parameters)
                .query((row, number) -> new ProductSummary(
                        row.getObject("id", UUID.class),
                        row.getString("name"),
                        ProductStatus.valueOf(row.getString("status")),
                        row.getString("slug"),
                        new Money(row.getLong("from_price_minor"), row.getString("currency")),
                        row.getString("image_url"),
                        row.getBoolean("in_stock")))
                .list();
        return PageResponse.of(items, page, size, total);
    }

    /** Current offers for the given SKUs, leaving out those that are not for sale. */
    List<VariantOffer> findOffers(List<String> skus) {
        return jdbc.sql("""
                select v.sku, v.name as variant_name, v.price_minor, p.id, p.name, p.currency,
                       (select i.url from product_images i where i.product_id = p.id and i.position = 0) as image_url,
                       (select max(a.available) from availability_ref a where a.sku = v.sku) as available
                from product_variants v join products p on p.id = v.product_id
                where v.sku in (:skus) and p.status = 'ACTIVE'
                order by v.sku
                """)
                .param("skus", skus)
                .query((row, number) -> new VariantOffer(
                        row.getString("sku"),
                        row.getString("variant_name"),
                        row.getObject("id", UUID.class),
                        row.getString("name"),
                        new Money(row.getLong("price_minor"), row.getString("currency")),
                        row.getString("image_url"),
                        // Null, for a SKU that was never in stock, is read as 0.
                        StockStatus.of(row.getInt("available"))))
                .list();
    }
}
