package com.fooddelivery.order;

import com.fooddelivery.order.model.Order;
import com.fooddelivery.order.model.OrderStatus;
import com.fooddelivery.order.service.OrderService;
import com.fooddelivery.order.service.PaymentGateway;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static com.fooddelivery.order.StartupTestDatabase.historyRow;
import static com.fooddelivery.order.StartupTestDatabase.migrationHistory;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Upgrade from ddl-auto=update: the order tables and a row exist, but no migration history.
 */
@SpringBootTest(properties = "spring.datasource.url=" + ExistingOrderTablesStartupTest.URL)
@ActiveProfiles("test")
class ExistingOrderTablesStartupTest {

    static final String URL = "jdbc:h2:mem:existingorders" + StartupTestDatabase.URL_OPTIONS;

    private static final UUID ORDER_ID = UUID.randomUUID();

    static {
        StartupTestDatabase.createHibernateOrderTables(StartupTestDatabase.connect(URL), ORDER_ID);
    }

    @Autowired OrderService orderService;

    @MockBean PaymentGateway paymentGateway;
    @MockBean RabbitTemplate rabbitTemplate;

    @Test
    void keepsStoredOrder() {
        Order order = orderService.getOrder(ORDER_ID);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(order.getDeliveryAddress()).isEqualTo("1 Old St");
        assertThat(order.getItems()).extracting(Order.OrderItem::getName).containsExactly("Soup");
        assertThat(migrationHistory(StartupTestDatabase.connect(URL)))
                .containsExactly(historyRow("0", "BASELINE"), historyRow("1", "SQL"));
    }
}
