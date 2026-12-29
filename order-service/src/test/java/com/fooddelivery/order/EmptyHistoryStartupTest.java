package com.fooddelivery.order;

import com.fooddelivery.order.service.PaymentGateway;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static com.fooddelivery.order.StartupTestDatabase.historyRow;
import static com.fooddelivery.order.StartupTestDatabase.migrationHistory;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The order tables exist next to a migration history table that holds no rows.
 */
@SpringBootTest(properties = "spring.datasource.url=" + EmptyHistoryStartupTest.URL)
@ActiveProfiles("test")
class EmptyHistoryStartupTest {

    static final String URL = "jdbc:h2:mem:emptyhistory" + StartupTestDatabase.URL_OPTIONS;

    static {
        JdbcTemplate jdbc = StartupTestDatabase.connect(URL);
        // Let Flyway create its own history table, then empty it.
        Flyway.configure().dataSource(URL, "sa", "").load().baseline();
        jdbc.update("delete from \"flyway_schema_history\"");
        StartupTestDatabase.createHibernateOrderTables(jdbc, UUID.randomUUID());
    }

    @MockBean PaymentGateway paymentGateway;
    @MockBean RabbitTemplate rabbitTemplate;

    @Test
    void recordsVersionOne_andKeepsRows() {
        JdbcTemplate jdbc = StartupTestDatabase.connect(URL);

        assertThat(migrationHistory(jdbc)).containsExactly(historyRow("1", "SQL"));
        assertThat(jdbc.queryForObject("select count(*) from orders", Integer.class)).isEqualTo(1);
    }
}
