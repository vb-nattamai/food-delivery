package com.fooddelivery.order;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Prepares and inspects the H2 databases used by the startup tests.
 */
final class StartupTestDatabase {

    /** Settings shared with the URL in application-test.properties. */
    static final String URL_OPTIONS = ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

    private StartupTestDatabase() {
    }

    static JdbcTemplate connect(String url) {
        return new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
    }

    /** Creates the order tables as ddl-auto=update did, and stores one order with one item. */
    static void createHibernateOrderTables(JdbcTemplate jdbc, UUID orderId) {
        jdbc.execute("""
                create table orders (
                    total_amount numeric(10,2) not null,
                    created_at timestamp(6) with time zone,
                    updated_at timestamp(6) with time zone,
                    customer_id uuid not null,
                    id uuid not null,
                    restaurant_id uuid not null,
                    delivery_address varchar(255) not null,
                    status varchar(255) not null check (status in ('PENDING','ACCEPTED','PREPARING',
                        'READY_FOR_PICKUP','IN_TRANSIT','DELIVERED','CANCELLED','REFUNDED')),
                    stripe_payment_intent_id varchar(255),
                    primary key (id)
                )""");
        jdbc.execute("""
                create table order_items (
                    quantity integer not null,
                    unit_price numeric(10,2) not null,
                    menu_item_id uuid not null,
                    order_id uuid not null,
                    name varchar(255) not null,
                    foreign key (order_id) references orders(id)
                )""");
        jdbc.update("""
                insert into orders (id, customer_id, restaurant_id, status, total_amount, delivery_address,
                        created_at, updated_at)
                values (?, ?, ?, 'ACCEPTED', 12.50, '1 Old St', current_timestamp, current_timestamp)""",
                orderId, UUID.randomUUID(), UUID.randomUUID());
        jdbc.update("""
                insert into order_items (order_id, menu_item_id, name, quantity, unit_price)
                values (?, ?, 'Soup', 1, 12.50)""",
                orderId, UUID.randomUUID());
    }

    /**
     * The recorded baseline and migrations. On H2, Flyway also adds a row of type TABLE, without a
     * version, when it creates the history table; that row is left out.
     */
    static List<Map<String, Object>> migrationHistory(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                select "version", "type", "success" from "flyway_schema_history"
                where "type" <> 'TABLE' order by "installed_rank\"""");
    }

    static Map<String, Object> historyRow(String version, String type) {
        return Map.of("version", version, "type", type, "success", true);
    }
}
