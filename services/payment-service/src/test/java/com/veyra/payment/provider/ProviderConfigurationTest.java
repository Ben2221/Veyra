package com.veyra.payment.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class ProviderConfigurationTest {

    private final MockEnvironment environment = new MockEnvironment()
            .withProperty("veyra.payment.simulator.url", "http://localhost:1")
            .withProperty("veyra.payment.simulator.api-key", "key")
            .withProperty("veyra.payment.simulator.webhook-secret", "secret");

    @Test
    void usesTheSimulatorOutsideProduction() {
        assertThat(provider("simulator").name()).isEqualTo("simulator");
    }

    @Test
    void refusesTheSimulatorInProduction() {
        environment.setActiveProfiles("production");
        assertThatThrownBy(() -> provider("simulator")).hasMessageContaining("production");
    }

    @Test
    void refusesToStartWithoutAProvider() {
        assertThatThrownBy(() -> provider("none")).isInstanceOf(IllegalStateException.class);
    }

    private PaymentProvider provider(String name) {
        return new ProviderConfiguration().paymentProvider(name, environment, RestClient.builder(),
                JsonMapper.builder().build());
    }
}
