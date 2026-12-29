package com.fooddelivery.order;

import com.fooddelivery.order.service.PaymentGateway;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static com.fooddelivery.order.StartupTestDatabase.historyRow;
import static com.fooddelivery.order.StartupTestDatabase.migrationHistory;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The service starts on a database that already holds another service's table.
 */
@SpringBootTest(properties = "spring.datasource.url=" + SharedSchemaStartupTest.URL)
@ActiveProfiles("test")
class SharedSchemaStartupTest {

    static final String URL = "jdbc:h2:mem:sharedschema" + StartupTestDatabase.URL_OPTIONS;

    private static final String COLUMNS_QUERY = """
            select column_name, data_type, is_nullable from information_schema.columns
            where table_name = 'restaurants' order by ordinal_position""";

    private static final List<Map<String, Object>> COLUMNS_BEFORE;
    private static final List<Map<String, Object>> ROWS_BEFORE;

    static {
        JdbcTemplate jdbc = StartupTestDatabase.connect(URL);
        jdbc.execute("create table restaurants (id integer primary key, name varchar(255) not null)");
        jdbc.update("insert into restaurants (id, name) values (1, 'Luigi')");
        COLUMNS_BEFORE = jdbc.queryForList(COLUMNS_QUERY);
        ROWS_BEFORE = jdbc.queryForList("select * from restaurants");
    }

    @MockBean PaymentGateway paymentGateway;
    @MockBean RabbitTemplate rabbitTemplate;

    @Test
    void createsOrderTables_andLeavesOtherTableUnchanged() {
        JdbcTemplate jdbc = StartupTestDatabase.connect(URL);

        assertThat(migrationHistory(jdbc))
                .containsExactly(historyRow("0", "BASELINE"), historyRow("1", "SQL"));
        assertThat(jdbc.queryForObject("select count(*) from orders", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from order_items", Integer.class)).isZero();
        assertThat(jdbc.queryForList(COLUMNS_QUERY)).isEqualTo(COLUMNS_BEFORE);
        assertThat(jdbc.queryForList("select * from restaurants")).isEqualTo(ROWS_BEFORE);
    }
}
