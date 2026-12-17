package com.veyra.payment.provider;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class ProviderConfiguration {

    /** Fails at startup rather than accepting orders that nobody can pay, or that anybody can pay for free. */
    @Bean
    PaymentProvider paymentProvider(@Value("${veyra.payment.provider}") String name, Environment environment,
            RestClient.Builder http, JsonMapper json) {
        if (!name.equals("simulator")) {
            throw new IllegalStateException("veyra.payment.provider names no known payment provider: " + name);
        }
        if (environment.acceptsProfiles(Profiles.of("production"))) {
            throw new IllegalStateException("The payment simulator must not be used in production");
        }
        return new SimulatorProvider(http, json,
                environment.getRequiredProperty("veyra.payment.simulator.url"),
                environment.getRequiredProperty("veyra.payment.simulator.api-key"),
                environment.getRequiredProperty("veyra.payment.simulator.webhook-secret"));
    }
}
