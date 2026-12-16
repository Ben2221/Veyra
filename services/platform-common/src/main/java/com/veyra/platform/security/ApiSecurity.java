package com.veyra.platform.security;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.servlet.HandlerExceptionResolver;

/** The part of the security configuration that is the same in every service. */
public class ApiSecurity {

    private final HandlerExceptionResolver exceptionResolver;

    public ApiSecurity(@Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.exceptionResolver = exceptionResolver;
    }

    public void applyDefaults(HttpSecurity http) throws Exception {
        // Security failures happen before a controller is chosen. Handing them to
        // ApiExceptionHandler gives them the same body as every other error.
        AuthenticationEntryPoint unauthenticated = (request, response, exception) ->
                exceptionResolver.resolveException(request, response, null, exception);
        AccessDeniedHandler forbidden = (request, response, exception) ->
                exceptionResolver.resolveException(request, response, null, exception);

        http
                // No endpoint accepts a cookie as proof of identity, except the SameSite=Strict
                // refresh cookie, so CSRF tokens would protect nothing.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(server -> server
                        .jwt(Customizer.withDefaults())
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler(forbidden))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler(forbidden));
    }
}
