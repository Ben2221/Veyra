package com.veyra.platform.messaging;

import org.apache.kafka.clients.consumer.ConsumerRecord;

/** Implemented by every listener, so that {@link DeadLetters} can hand it a message again. */
public interface TopicListener {

    String topic();

    void receive(ConsumerRecord<String, String> record);
}
