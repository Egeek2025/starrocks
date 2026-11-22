// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;

import java.time.Duration;
import java.util.Properties;
import java.util.function.Consumer;

/**
 * The Kafka side of {@link EventSender}: one producer for topic od.kafka.topic (D1181). kafka-clients is relocated
 * into the plugin (com.onedata.sr.collector.shaded.org.apache.kafka, pom), so the FE's own copy is never used.
 *
 * <ul>
 *   <li>The serializers are passed as objects, not as class names: a class name in the configuration is looked up by
 *   name, which the relocation may not have rewritten (audit-b12 R3).</li>
 *   <li>No compression: the JNI codecs (zstd, snappy, lz4) are not in the plugin (they cannot be relocated).</li>
 *   <li>acks=1, no idempotence (no IDEMPOTENT_WRITE right needed); a send blocks the sender thread at most
 *   {@value #MAX_BLOCK_MS} ms for metadata, never a query.</li>
 *   <li>The producer is created with the plugin's class loader as the context loader, for the classes Kafka looks up
 *   by name (metrics reporters).</li>
 * </ul>
 */
final class KafkaTransport implements EventSender.Transport {
    static final int MAX_BLOCK_MS = 5000;

    private final Producer<String, String> producer;
    private final String topic;

    KafkaTransport(CollectorConfig config, String feHost) {
        this.topic = config.kafkaTopic();
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, config.kafkaBootstrapServers());
        p.put(ProducerConfig.CLIENT_ID_CONFIG, "od-runtime-collector-" + feHost);
        p.put(ProducerConfig.ACKS_CONFIG, "1");
        p.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "false");
        p.put(ProducerConfig.COMPRESSION_TYPE_CONFIG, "none");
        p.put(ProducerConfig.LINGER_MS_CONFIG, "100");
        p.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, String.valueOf(MAX_BLOCK_MS));
        p.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, "10000");
        p.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, "30000");
        Thread t = Thread.currentThread();
        ClassLoader saved = t.getContextClassLoader();
        t.setContextClassLoader(KafkaTransport.class.getClassLoader());
        try {
            this.producer = new KafkaProducer<>(p, new StringSerializer(), new StringSerializer());
        } finally {
            t.setContextClassLoader(saved);
        }
    }

    @Override
    public void send(String key, String value, Consumer<Exception> done) {
        producer.send(new ProducerRecord<>(topic, key, value), (metadata, error) -> done.accept(error));
    }

    @Override
    public void close() {
        producer.close(Duration.ofSeconds(5));
    }
}
