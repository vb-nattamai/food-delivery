package com.fooddelivery.gateway

import com.sun.net.httpserver.HttpServer
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpHeaders
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.reactive.server.WebTestClient
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

private const val TEST_SECRET = "test-only-jwt-secret-test-only-jwt-secret"
private const val WEB_APP = "http://localhost:5173"

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["jwt.secret=$TEST_SECRET"],
)
class CorsTest(@Autowired private val client: WebTestClient) {

    @BeforeEach
    fun resetStub() {
        receivedCustomerIds.clear()
    }

    @Test
    fun `preflight from the default origin succeeds without a token`() {
        client.options().uri("/orders")
            .header(HttpHeaders.ORIGIN, WEB_APP)
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type")
            .exchange()
            .expectStatus().isOk()
            .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_APP)
            .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS) { value: String ->
                assertThat(value).contains("POST")
            }
            .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS) { value: String ->
                assertThat(value.lowercase()).contains("authorization", "content-type")
            }
    }

    @Test
    fun `PATCH preflight for a driver location succeeds without a token`() {
        client.options().uri("/drivers/1/location")
            .header(HttpHeaders.ORIGIN, WEB_APP)
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PATCH")
            .exchange()
            .expectStatus().isOk()
            .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_APP)
    }

    @Test
    fun `preflight from another origin is rejected`() {
        client.options().uri("/orders")
            .header(HttpHeaders.ORIGIN, "http://evil.example")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
            .exchange()
            .expectStatus().isForbidden()
            .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)
    }

    @Test
    fun `preflight with a disallowed method is rejected`() {
        client.options().uri("/orders")
            .header(HttpHeaders.ORIGIN, WEB_APP)
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "DELETE")
            .exchange()
            .expectStatus().isForbidden()
    }

    @Test
    fun `request without a token gets a readable 401`() {
        client.get().uri("/orders")
            .header(HttpHeaders.ORIGIN, WEB_APP)
            .exchange()
            .expectStatus().isUnauthorized()
            .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_APP)

        assertThat(receivedCustomerIds).isEmpty()
    }

    @Test
    fun `request with an invalid token gets a readable 401`() {
        client.get().uri("/orders")
            .header(HttpHeaders.ORIGIN, WEB_APP)
            .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt")
            .exchange()
            .expectStatus().isUnauthorized()
            .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_APP)

        assertThat(receivedCustomerIds).isEmpty()
    }

    @Test
    fun `request with a valid token is forwarded with the customer id`() {
        client.get().uri("/orders")
            .header(HttpHeaders.ORIGIN, WEB_APP)
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${token()}")
            .exchange()
            .expectStatus().isOk()
            .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_APP)

        assertThat(receivedCustomerIds).containsExactly("customer-1")
    }

    @Test
    fun `request without an origin is forwarded as before`() {
        client.get().uri("/orders")
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${token()}")
            .exchange()
            .expectStatus().isOk()

        assertThat(receivedCustomerIds).containsExactly("customer-1")
    }

    private fun token(): String =
        Jwts.builder()
            .subject("customer-1")
            .signWith(Keys.hmacShaKeyFor(TEST_SECRET.toByteArray()))
            .compact()

    companion object {
        private val receivedCustomerIds = CopyOnWriteArrayList<String>()

        private val orderService = HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
            createContext("/") { exchange ->
                receivedCustomerIds.add(exchange.requestHeaders.getFirst("X-Customer-Id") ?: "")
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }
            start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun orderServiceUrl(registry: DynamicPropertyRegistry) {
            registry.add("ORDER_SERVICE_URL") { "http://localhost:${orderService.address.port}" }
        }

        @JvmStatic
        @AfterAll
        fun stopStub() {
            orderService.stop(0)
        }
    }
}
