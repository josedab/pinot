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
import java.io.BufferedWriter;
import java.io.FileWriter;
import java.io.IOException;
import org.apache.pinot.spi.env.PinotConfiguration;
import org.apache.pinot.spi.security.AuditEvent;
import org.apache.pinot.spi.security.AuditSink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * File-based audit sink.
 * Writes audit events to a JSON-lines file (one JSON object per line).
 *
 * Configuration:
 * - pinot.audit.file.path: Path to audit log file
 */
public class FileAuditSink implements AuditSink {
  private static final Logger LOGGER = LoggerFactory.getLogger(FileAuditSink.class);
  private static final String FILE_PATH_CONFIG = "pinot.audit.file.path";

  private BufferedWriter _writer;
  private final ObjectMapper _objectMapper;

  public FileAuditSink() {
    _objectMapper = new ObjectMapper();
  }

  @Override
  public void init(PinotConfiguration config) {
    String filePath = config.getProperty(FILE_PATH_CONFIG);
    if (filePath == null) {
      throw new IllegalArgumentException("Missing required configuration: " + FILE_PATH_CONFIG);
    }

    try {
      _writer = new BufferedWriter(new FileWriter(filePath, true)); // Append mode
      LOGGER.info("Initialized file audit sink writing to: {}", filePath);
    } catch (IOException e) {
      throw new RuntimeException("Failed to initialize audit log file: " + filePath, e);
    }
  }

  @Override
  public synchronized void write(AuditEvent event) throws IOException {
    if (_writer == null) {
      throw new IllegalStateException("FileAuditSink not initialized");
    }

    String json = _objectMapper.writeValueAsString(event);
    _writer.write(json);
    _writer.newLine();
    _writer.flush();
  }

  @Override
  public synchronized void close() {
    if (_writer != null) {
      try {
        _writer.close();
      } catch (IOException e) {
        LOGGER.error("Failed to close audit log file", e);
      }
    }
  }
}
