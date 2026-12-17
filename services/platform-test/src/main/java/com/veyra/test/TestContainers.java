package com.veyra.test;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Containers shared by all tests of one module. Testcontainers removes them when the JVM exits. */
public final class TestContainers {

    private TestContainers() {
    }

    private static final class Postgres {
        static final PostgreSQLContainer INSTANCE =
                new PostgreSQLContainer(DockerImageName.parse("postgres:17.12-alpine"));

        static {
            INSTANCE.start();
        }
    }

    private static final class Redis {
        static final GenericContainer<?> INSTANCE =
                new GenericContainer<>(DockerImageName.parse("redis:8.10.5-alpine")).withExposedPorts(6379);

        static {
            INSTANCE.start();
        }
    }

    public static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> Postgres.INSTANCE.getJdbcUrl());
        registry.add("spring.datasource.username", () -> Postgres.INSTANCE.getUsername());
        registry.add("spring.datasource.password", () -> Postgres.INSTANCE.getPassword());
    }

    public static void redis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", () -> Redis.INSTANCE.getHost());
        registry.add("spring.data.redis.port", () -> Redis.INSTANCE.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
    }

    public static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", TestKafka::bootstrapServers);
    }
}
