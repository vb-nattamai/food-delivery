package com.fooddelivery.gateway

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.http.HttpHeaders
import org.springframework.test.web.reactive.server.WebTestClient

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["ALLOWED_ORIGINS=http://a.example,http://b.example"],
)
class CorsAllowedOriginsTest(@Autowired private val client: WebTestClient) {

    @ParameterizedTest
    @ValueSource(strings = ["http://a.example", "http://b.example"])
    fun `preflight from each configured origin succeeds`(origin: String) {
        preflight(origin)
            .expectStatus().isOk()
            .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin)
    }

    @Test
    fun `the default origin is rejected when other origins are configured`() {
        preflight("http://localhost:5173")
            .expectStatus().isForbidden()
            .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)
    }

    @ParameterizedTest
    @ValueSource(strings = ["*", "http://a.example, *"])
    fun `startup fails when a wildcard origin is configured`(origins: String) {
        ApplicationContextRunner()
            .withUserConfiguration(CorsConfig::class.java)
            .withPropertyValues("cors.allowed-origins=$origins")
            .run { context ->
                assertThat(context.startupFailure)
                    .rootCause()
                    .hasMessageContaining("ALLOWED_ORIGINS")
            }
    }

    private fun preflight(origin: String): WebTestClient.ResponseSpec =
        client.options().uri("/orders")
            .header(HttpHeaders.ORIGIN, origin)
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
            .exchange()
}
