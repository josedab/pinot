/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.pinot.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.apache.pinot.spi.env.PinotConfiguration;
import org.apache.pinot.spi.security.AuditEvent;
import org.apache.pinot.spi.security.AuditSink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * Kafka-based audit sink for centralized logging.
 *
 * This is a skeleton implementation. In production, this would use the Kafka client
 * to send audit events to a Kafka topic for centralized collection and analysis.
 *
 * Configuration:
 * - pinot.audit.kafka.topic: Kafka topic name
 * - pinot.audit.kafka.bootstrap.servers: Kafka bootstrap servers
 *
 * Note: Requires Kafka client library as a dependency.
 */
public class KafkaAuditSink implements AuditSink {
  private static final Logger LOGGER = LoggerFactory.getLogger(KafkaAuditSink.class);

  private String _topic;
  private String _bootstrapServers;
  private final ObjectMapper _objectMapper;

  public KafkaAuditSink() {
    _objectMapper = new ObjectMapper();
  }

  @Override
  public void init(PinotConfiguration config) {
    _topic = config.getProperty("pinot.audit.kafka.topic");
    _bootstrapServers = config.getProperty("pinot.audit.kafka.bootstrap.servers");

    if (_topic == null || _bootstrapServers == null) {
      throw new IllegalArgumentException(
          "Missing required Kafka configuration: kafka.topic and kafka.bootstrap.servers");
    }

    /*
     * Real implementation would initialize Kafka producer:
     *
     * Properties props = new Properties();
     * props.put("bootstrap.servers", _bootstrapServers);
     * props.put("key.serializer", "org.apache.kafka.common.serialization.StringSerializer");
     * props.put("value.serializer", "org.apache.kafka.common.serialization.StringSerializer");
     *
     * _producer = new KafkaProducer<>(props);
     */

    LOGGER.info("Initialized Kafka audit sink for topic: {}", _topic);
  }

  @Override
  public void write(AuditEvent event) throws IOException {
    String json = _objectMapper.writeValueAsString(event);

    /*
     * Real implementation would send to Kafka:
     *
     * ProducerRecord<String, String> record = new ProducerRecord<>(_topic, json);
     * _producer.send(record, (metadata, exception) -> {
     *   if (exception != null) {
     *     LOGGER.error("Failed to send audit event to Kafka", exception);
     *   }
     * });
     */

    LOGGER.debug("Would send audit event to Kafka topic {}: {}", _topic, json);
  }

  @Override
  public void close() {
    /*
     * Real implementation would close Kafka producer:
     *
     * if (_producer != null) {
     *   _producer.close();
     * }
     */
  }
}
