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

import java.util.Map;
import org.apache.pinot.spi.security.AuditEvent;
import org.apache.pinot.spi.security.AuditEventType;
import org.apache.pinot.spi.security.AuditSink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * Central audit logger for security events.
 *
 * This logger writes audit events to configured sinks (file, Kafka, etc.)
 * and also logs to SLF4J for local debugging.
 *
 * Audit events are never allowed to fail the main request - failures are logged
 * but the request continues.
 */
public class AuditLogger {
  private static final Logger LOGGER = LoggerFactory.getLogger(AuditLogger.class);

  private final AuditSink _sink;
  private final boolean _enabled;

  public AuditLogger(AuditSink sink, boolean enabled) {
    _sink = sink;
    _enabled = enabled;
  }

  /**
   * Log an audit event.
   *
   * @param event The audit event to log
   */
  public void log(AuditEvent event) {
    if (!_enabled) {
      return;
    }

    try {
      // Write to sink
      if (_sink != null) {
        _sink.write(event);
      }

      // Also log to SLF4J for local debugging
      LOGGER.info("AUDIT: {} by {} on {} - {}",
          event.getType(),
          event.getPrincipal(),
          event.getResource(),
          event.getResult());

    } catch (Exception e) {
      // Never fail request due to audit logging
      LOGGER.error("Failed to write audit log", e);
    }
  }

  /**
   * Log a query execution event.
   *
   * @param userId User who executed the query
   * @param query SQL query
   * @param success Whether the query succeeded
   */
  public void logQueryExecution(String userId, String query, boolean success) {
    AuditEvent event = AuditEvent.builder()
        .type(AuditEventType.QUERY_EXECUTE)
        .timestamp(System.currentTimeMillis())
        .principal(userId != null ? userId : "anonymous")
        .resource("SQL:" + truncate(query, 200))
        .result(success ? "SUCCESS" : "FAILURE")
        .metadata(Map.of("query_length", query.length()))
        .build();

    log(event);
  }

  /**
   * Log an authorization decision.
   *
   * @param userId User requesting access
   * @param resource Resource being accessed
   * @param allowed Whether access was allowed
   */
  public void logAuthorizationDecision(String userId, String resource, boolean allowed) {
    AuditEvent event = AuditEvent.builder()
        .type(allowed ? AuditEventType.AUTHZ_ALLOW : AuditEventType.AUTHZ_DENY)
        .timestamp(System.currentTimeMillis())
        .principal(userId != null ? userId : "anonymous")
        .resource(resource)
        .result(allowed ? "ALLOW" : "DENY")
        .build();

    log(event);
  }

  /**
   * Log an authentication attempt.
   *
   * @param userId User attempting to authenticate
   * @param success Whether authentication succeeded
   * @param reason Reason for failure (if applicable)
   */
  public void logAuthenticationAttempt(String userId, boolean success, String reason) {
    AuditEvent event = AuditEvent.builder()
        .type(success ? AuditEventType.AUTH_LOGIN_SUCCESS : AuditEventType.AUTH_LOGIN_FAILURE)
        .timestamp(System.currentTimeMillis())
        .principal(userId != null ? userId : "unknown")
        .resource("authentication")
        .result(success ? "SUCCESS" : "FAILURE")
        .metadata(reason != null ? Map.of("reason", reason) : Map.of())
        .build();

    log(event);
  }

  /**
   * Log a table operation (create, update, delete).
   *
   * @param userId User performing the operation
   * @param tableName Table name
   * @param operation Operation type (CREATE, UPDATE, DELETE)
   * @param success Whether the operation succeeded
   */
  public void logTableOperation(String userId, String tableName, String operation, boolean success) {
    AuditEventType eventType;
    switch (operation.toUpperCase()) {
      case "CREATE":
        eventType = AuditEventType.TABLE_CREATE;
        break;
      case "UPDATE":
        eventType = AuditEventType.TABLE_UPDATE;
        break;
      case "DELETE":
        eventType = AuditEventType.TABLE_DELETE;
        break;
      default:
        LOGGER.warn("Unknown table operation: {}", operation);
        return;
    }

    AuditEvent event = AuditEvent.builder()
        .type(eventType)
        .timestamp(System.currentTimeMillis())
        .principal(userId != null ? userId : "anonymous")
        .resource("table:" + tableName)
        .result(success ? "SUCCESS" : "FAILURE")
        .build();

    log(event);
  }

  /**
   * Truncate a string to a maximum length.
   *
   * @param str String to truncate
   * @param maxLength Maximum length
   * @return Truncated string
   */
  private String truncate(String str, int maxLength) {
    if (str == null) {
      return null;
    }
    if (str.length() <= maxLength) {
      return str;
    }
    return str.substring(0, maxLength) + "...";
  }
}
