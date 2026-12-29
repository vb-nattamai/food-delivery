package com.fooddelivery.order;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.fooddelivery.order.StartupTestDatabase.historyRow;
import static com.fooddelivery.order.StartupTestDatabase.migrationHistory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Starts the service by hand, for the cases that need two starts or a failed one.
 */
class SchemaMigrationStartupTest {

    private ConfigurableApplicationContext start(String url) {
        return new SpringApplicationBuilder(OrderServiceApplication.class)
                .profiles("test")
                .run("--server.port=0", "--spring.datasource.url=" + url);
    }

    @Test
    void emptyDatabaseIsMigratedOnce() {
        String url = "jdbc:h2:mem:emptydatabase" + StartupTestDatabase.URL_OPTIONS;
        JdbcTemplate jdbc = StartupTestDatabase.connect(url);

        start(url).close();
        assertThat(migrationHistory(jdbc)).containsExactly(historyRow("1", "SQL"));
        assertThat(jdbc.queryForObject("select count(*) from orders", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from order_items", Integer.class)).isZero();

        start(url).close();
        assertThat(migrationHistory(jdbc)).containsExactly(historyRow("1", "SQL"));
    }

    @Test
    void missingColumnFailsValidation() {
        String url = "jdbc:h2:mem:missingcolumn" + StartupTestDatabase.URL_OPTIONS;
        JdbcTemplate jdbc = StartupTestDatabase.connect(url);
        jdbc.execute("""
                create table orders (
                    id uuid primary key,
                    customer_id uuid not null,
                    restaurant_id uuid not null,
                    status varchar(255) not null,
                    total_amount numeric(10,2) not null,
                    stripe_payment_intent_id varchar(255),
                    created_at timestamp(6) with time zone,
                    updated_at timestamp(6) with time zone
                )""");

        assertThatThrownBy(() -> start(url))
                .hasStackTraceContaining("Schema-validation: missing column [delivery_address]");
        assertThat(jdbc.queryForObject("""
                select count(*) from information_schema.columns
                where table_name = 'orders' and column_name = 'delivery_address'""", Integer.class)).isZero();
    }
}
