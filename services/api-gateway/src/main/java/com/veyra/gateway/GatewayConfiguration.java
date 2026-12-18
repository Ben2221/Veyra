package com.veyra.gateway;

import java.time.Duration;
import java.util.List;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

@Configuration(proxyBeanMethods = false)
@EnableWebFluxSecurity
public class GatewayConfiguration {

    /**
     * A first check at the edge. Every service verifies the token again and applies its own
     * rules, so a mistake here does not open a service.
     */
    @Bean
    SecurityWebFilterChain securityFilterChain(ServerHttpSecurity http, Problems problems) {
        ServerAuthenticationEntryPoint unauthenticated = (exchange, exception) -> {
            exchange.getResponse().getHeaders().set("WWW-Authenticate", "Bearer");
            return problems.write(exchange, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED",
                    "A valid access token is required.");
        };
        ServerAccessDeniedHandler forbidden = (exchange, exception) ->
                problems.write(exchange, HttpStatus.FORBIDDEN, "FORBIDDEN",
                        "Your role does not allow this action.");

        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .cors(Customizer.withDefaults())
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers("/actuator/**").permitAll()
                        .pathMatchers("/api/v1/auth/**").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/products/**", "/api/v1/categories/**").permitAll()
                        // The payment provider has no token. The Payment Service checks its signature.
                        .pathMatchers(HttpMethod.POST, "/api/v1/payments/webhooks").permitAll()
                        .pathMatchers("/api/v1/admin/inventory/**", "/api/v1/fulfillment/**")
                        .hasAnyRole("ADMIN", "WAREHOUSE_MANAGER")
                        .pathMatchers(HttpMethod.GET, "/api/v1/admin/warehouses").hasAnyRole("ADMIN", "WAREHOUSE_MANAGER")
                        .pathMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .anyExchange().authenticated())
                .oauth2ResourceServer(server -> server
                        .jwt(Customizer.withDefaults())
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler(forbidden))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler(forbidden))
                .build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(GatewayProperties properties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(properties.allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key", "X-Correlation-Id"));
        cors.setExposedHeaders(List.of("X-Correlation-Id", "Retry-After"));
        cors.setAllowCredentials(true);
        cors.setMaxAge(Duration.ofHours(1));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }

    @Bean
    @Primary
    RedisRateLimiter generalRateLimiter(GatewayProperties properties) {
        return limiter(properties.general());
    }

    @Bean
    RedisRateLimiter credentialRateLimiter(GatewayProperties properties) {
        return limiter(properties.credentials());
    }

    private static RedisRateLimiter limiter(GatewayProperties.Limit limit) {
        return new RedisRateLimiter(limit.perSecond(), limit.burst(), limit.cost());
    }
}
