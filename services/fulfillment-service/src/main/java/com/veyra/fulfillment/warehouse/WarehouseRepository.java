package com.veyra.fulfillment.warehouse;

import com.veyra.fulfillment.Address;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Rows have two versions. {@code version} counts the changes made by people. {@code event_version}
 * also counts changes of the load, and lets consumers of WarehouseUpdated ignore outdated events.
 */
@Repository
class WarehouseRepository {

    /** A warehouse in the state that an event describes. */
    record Announced(Warehouse warehouse, long eventVersion) {
    }

    private final JdbcClient jdbc;

    WarehouseRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Warehouse> list() {
        return jdbc.sql("select * from warehouses order by priority, code").query(Warehouse::from).list();
    }

    Optional<Warehouse> find(UUID id) {
        return jdbc.sql("select * from warehouses where id = :id").param("id", id).query(Warehouse::from).optional();
    }

    /** @return empty if the code is taken */
    Optional<Announced> insert(UUID id, String code, WarehouseDetails details) {
        return jdbc.sql("""
                insert into warehouses (id, code, name, line1, line2, city, region, postal_code, country_code, active,
                                        priority, daily_capacity, open_orders, version, event_version)
                values (:id, :code, :name, :line1, :line2, :city, :region, :postalCode, :countryCode, :active,
                        :priority, :dailyCapacity, 0, 0, 1)
                on conflict (code) do nothing
                returning *
                """)
                .param("id", id).param("code", code).params(columns(details))
                .query(WarehouseRepository::announced).optional();
    }

    /** @return empty if somebody else has changed the warehouse since the given version was read */
    Optional<Announced> update(UUID id, long version, WarehouseDetails details) {
        return jdbc.sql("""
                update warehouses
                   set name = :name, line1 = :line1, line2 = :line2, city = :city, region = :region,
                       postal_code = :postalCode, country_code = :countryCode, active = :active,
                       priority = :priority, daily_capacity = :dailyCapacity,
                       version = version + 1, event_version = event_version + 1, updated_at = now()
                 where id = :id and version = :version
                returning *
                """)
                .param("id", id).param("version", version).params(columns(details))
                .query(WarehouseRepository::announced).optional();
    }

    /** Recounts open orders and returns the warehouses whose number has changed. Safe on several instances. */
    List<Announced> refreshLoad() {
        return jdbc.sql("""
                update warehouses w
                   set open_orders = load.orders, event_version = w.event_version + 1, updated_at = now()
                  from (select c.id, count(f.id) as orders
                          from warehouses c
                          left join fulfillment_orders f
                            on f.warehouse_id = c.id and f.status in ('ASSIGNED', 'PICKING', 'PACKED')
                         group by c.id) load
                 where load.id = w.id and w.open_orders <> load.orders
                returning w.*
                """)
                .query(WarehouseRepository::announced).list();
    }

    private static Announced announced(ResultSet row, int number) throws SQLException {
        return new Announced(Warehouse.from(row, number), row.getLong("event_version"));
    }

    private static Map<String, Object> columns(WarehouseDetails details) {
        Address address = details.address();
        Map<String, Object> columns = new HashMap<>();
        columns.put("name", details.name());
        columns.put("line1", address.line1());
        columns.put("line2", address.line2());
        columns.put("city", address.city());
        columns.put("region", address.region());
        columns.put("postalCode", address.postalCode());
        columns.put("countryCode", address.countryCode());
        columns.put("active", details.active());
        columns.put("priority", details.priority());
        columns.put("dailyCapacity", details.dailyCapacity());
        return columns;
    }
}
