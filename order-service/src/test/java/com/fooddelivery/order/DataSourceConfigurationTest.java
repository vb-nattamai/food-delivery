package com.fooddelivery.order;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks the datasource settings bound from the real application.properties.
 * No DataSource is created, so no database connection is opened.
 */
class DataSourceConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(DataSourcePropertiesConfig.class);

    @Test
    void postgresUrlSelectsPostgresDriver() {
        contextRunner
                .withPropertyValues("SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/fooddelivery")
                .run(context -> {
                    DataSourceProperties properties = context.getBean(DataSourceProperties.class);
                    assertThat(properties.getUrl()).isEqualTo("jdbc:postgresql://postgres:5432/fooddelivery");
                    assertThat(properties.determineDriverClassName()).isEqualTo("org.postgresql.Driver");
                });
    }

    @Test
    void defaultsPointToLocalPostgres() {
        contextRunner.run(context -> {
            DataSourceProperties properties = context.getBean(DataSourceProperties.class);
            assertThat(properties.getUrl()).isEqualTo("jdbc:postgresql://localhost:5432/fooddelivery");
            assertThat(properties.getUsername()).isEqualTo("fooddelivery");
            assertThat(properties.getPassword()).isEmpty();
            assertThat(properties.determineDriverClassName()).isEqualTo("org.postgresql.Driver");
        });
    }

    @Test
    void usernameCanBeOverridden() {
        contextRunner
                .withPropertyValues("SPRING_DATASOURCE_USERNAME=other")
                .run(context -> assertThat(context.getBean(DataSourceProperties.class).getUsername())
                        .isEqualTo("other"));
    }

    @Test
    void testProfileStillUsesH2() {
        contextRunner
                .withPropertyValues("spring.profiles.active=test")
                .run(context -> {
                    DataSourceProperties properties = context.getBean(DataSourceProperties.class);
                    assertThat(properties.getUrl()).isEqualTo(
                            "jdbc:h2:mem:testdb;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
                    assertThat(properties.determineDriverClassName()).isEqualTo("org.h2.Driver");
                });
    }

    @EnableConfigurationProperties(DataSourceProperties.class)
    static class DataSourcePropertiesConfig {
    }
}
