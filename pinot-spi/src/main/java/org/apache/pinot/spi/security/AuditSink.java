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
package org.apache.pinot.spi.security;

import java.io.IOException;
import org.apache.pinot.spi.env.PinotConfiguration;


/**
 * Interface for audit log sinks.
 * Implementations can write audit events to various destinations (files, Kafka, databases, etc.)
 */
public interface AuditSink {

  /**
   * Initialize the sink with configuration.
   *
   * @param config Configuration for the sink
   */
  void init(PinotConfiguration config);

  /**
   * Write an audit event to the sink.
   *
   * @param event The audit event to write
   * @throws IOException if writing fails
   */
  void write(AuditEvent event) throws IOException;

  /**
   * Close the sink and cleanup resources.
   */
  void close();
}
