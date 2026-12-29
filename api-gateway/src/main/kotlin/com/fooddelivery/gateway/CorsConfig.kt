package com.fooddelivery.gateway

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.reactive.CorsWebFilter
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource

/**
 * CORS for the web app.
 *
 * A [CorsWebFilter] runs before the gateway filters, so preflight requests are
 * answered without a token and error responses (such as the 401 from
 * [JwtAuthFilter]) still carry the CORS headers.
 */
@Configuration
class CorsConfig {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun corsWebFilter(
        @Value("\${cors.allowed-origins}") allowedOrigins: String,
    ): CorsWebFilter {
        val origins = allowedOrigins.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        require("*" !in origins) { "ALLOWED_ORIGINS must list explicit origins, '*' is not allowed" }

        val config = CorsConfiguration().apply {
            this.allowedOrigins = origins
            allowedMethods = listOf(HttpMethod.GET, HttpMethod.POST, HttpMethod.PATCH).map { it.name() }
            allowedHeaders = listOf(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE)
        }
        val source = UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration("/**", config)
        }
        return CorsWebFilter(source)
    }
}
