package com.veyra.simulator;

import java.util.Map;

public final class SimulatorApplication {

    private SimulatorApplication() {
    }

    public static void main(String[] args) {
        Map<String, String> settings = System.getenv();
        PaymentSimulator simulator = new PaymentSimulator(8095, required(settings, "SIMULATOR_PUBLIC_URL"),
                required(settings, "SIMULATOR_API_KEY"), required(settings, "SIMULATOR_WEBHOOK_SECRET"));
        simulator.sendWebhooksTo(required(settings, "SIMULATOR_WEBHOOK_URL"));
        System.out.println("The payment simulator is ready");
    }

    private static String required(Map<String, String> settings, String name) {
        String value = settings.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is not set");
        }
        return value;
    }
}
