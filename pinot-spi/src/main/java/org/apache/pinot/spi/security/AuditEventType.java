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


/**
 * Types of security audit events that can be logged.
 */
public enum AuditEventType {
  // Authentication events
  AUTH_LOGIN_SUCCESS,
  AUTH_LOGIN_FAILURE,
  AUTH_LOGOUT,
  AUTH_TOKEN_REFRESH,

  // Authorization events
  AUTHZ_ALLOW,
  AUTHZ_DENY,

  // Data access events
  QUERY_EXECUTE,
  QUERY_TIMEOUT,
  QUERY_ERROR,

  // Admin operation events
  TABLE_CREATE,
  TABLE_UPDATE,
  TABLE_DELETE,
  SCHEMA_CREATE,
  SCHEMA_UPDATE,
  SEGMENT_UPLOAD,
  SEGMENT_DELETE,

  // Configuration events
  CONFIG_UPDATE,
  CONFIG_VIEW
}
