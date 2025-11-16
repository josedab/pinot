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

import java.util.Collections;
import java.util.Map;


/**
 * Represents a security audit event.
 */
public class AuditEvent {
  private final AuditEventType _type;
  private final long _timestamp;
  private final String _principal;
  private final String _resource;
  private final String _result;
  private final Map<String, Object> _metadata;

  private AuditEvent(Builder builder) {
    _type = builder._type;
    _timestamp = builder._timestamp;
    _principal = builder._principal;
    _resource = builder._resource;
    _result = builder._result;
    _metadata = builder._metadata != null ? builder._metadata : Collections.emptyMap();
  }

  public AuditEventType getType() {
    return _type;
  }

  public long getTimestamp() {
    return _timestamp;
  }

  public String getPrincipal() {
    return _principal;
  }

  public String getResource() {
    return _resource;
  }

  public String getResult() {
    return _result;
  }

  public Map<String, Object> getMetadata() {
    return _metadata;
  }

  public static Builder builder() {
    return new Builder();
  }

  public static class Builder {
    private AuditEventType _type;
    private long _timestamp;
    private String _principal;
    private String _resource;
    private String _result;
    private Map<String, Object> _metadata;

    public Builder type(AuditEventType type) {
      _type = type;
      return this;
    }

    public Builder timestamp(long timestamp) {
      _timestamp = timestamp;
      return this;
    }

    public Builder principal(String principal) {
      _principal = principal;
      return this;
    }

    public Builder resource(String resource) {
      _resource = resource;
      return this;
    }

    public Builder result(String result) {
      _result = result;
      return this;
    }

    public Builder metadata(Map<String, Object> metadata) {
      _metadata = metadata;
      return this;
    }

    public AuditEvent build() {
      return new AuditEvent(this);
    }
  }
}
