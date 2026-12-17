package com.veyra.inventory;

import com.veyra.platform.security.ApiSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ApiSecurity apiSecurity) throws Exception {
        apiSecurity.applyDefaults(http);
        return http
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers("/actuator/**", "/v3/api-docs/**").permitAll()
                        .requestMatchers("/api/v1/admin/dead-letters/**").hasRole("ADMIN")
                        .anyRequest().hasAnyRole("ADMIN", "WAREHOUSE_MANAGER"))
                .build();
    }
}
