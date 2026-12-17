package com.veyra.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * A broker with the topics of infra/kafka/topics.txt, plus access to it from outside the service
 * under test. Like the real broker it refuses undeclared topics, so a misspelled name fails a test.
 */
public final class TestKafka {

    private static final KafkaContainer BROKER = start();
    private static final KafkaProducer<String, String> PRODUCER = new KafkaProducer<>(
            Map.of("bootstrap.servers", BROKER.getBootstrapServers()), new StringSerializer(), new StringSerializer());

    private TestKafka() {
    }

    static String bootstrapServers() {
        return BROKER.getBootstrapServers();
    }

    public static void send(String topic, Object key, String value) {
        try {
            PRODUCER.send(new ProducerRecord<>(topic, key.toString(), value)).get();
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Everything the topic contains for this key now, oldest first. */
    public static List<String> values(String topic, Object key) {
        Map<String, Object> settings = Map.of("bootstrap.servers", BROKER.getBootstrapServers(),
                "enable.auto.commit", false);
        try (var consumer = new KafkaConsumer<>(settings, new StringDeserializer(), new StringDeserializer())) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                    .map(partition -> new TopicPartition(topic, partition.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> end = consumer.endOffsets(partitions);
            List<String> values = new ArrayList<>();
            while (partitions.stream().anyMatch(partition -> consumer.position(partition) < end.get(partition))) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(200))) {
                    if (key.toString().equals(record.key())) {
                        values.add(record.value());
                    }
                }
            }
            return values;
        }
    }

    private static KafkaContainer start() {
        KafkaContainer broker = new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"))
                .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
        broker.start();
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", broker.getBootstrapServers()))) {
            admin.createTopics(declaredTopics()).all().get();
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
        return broker;
    }

    private static List<NewTopic> declaredTopics() {
        Path directory = Path.of("").toAbsolutePath();
        while (!Files.exists(directory.resolve("infra/kafka/topics.txt"))) {
            directory = directory.getParent();
            if (directory == null) {
                throw new IllegalStateException("infra/kafka/topics.txt was not found above the working directory");
            }
        }
        try {
            return Files.readAllLines(directory.resolve("infra/kafka/topics.txt")).stream()
                    .filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .map(line -> line.split("\\s+"))
                    .map(fields -> new NewTopic(fields[0], Integer.parseInt(fields[1]), (short) 1))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
