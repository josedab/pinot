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

import org.apache.pinot.spi.env.PinotConfiguration;
import org.apache.pinot.spi.utils.annotations.InterfaceAudience;
import org.apache.pinot.spi.utils.annotations.InterfaceStability;


/**
 * Interface for secret management providers.
 *
 * Implementations can integrate with external secret management systems such as:
 * - HashiCorp Vault
 * - AWS Secrets Manager
 * - Azure Key Vault
 * - GCP Secret Manager
 *
 * This allows Pinot to retrieve sensitive configuration values (passwords, tokens, keys)
 * from secure external sources rather than storing them in plain text configuration files.
 */
@InterfaceAudience.Public
@InterfaceStability.Evolving
public interface SecretProvider {

  /**
   * Initialize the provider with configuration.
   *
   * @param config Configuration containing provider-specific settings
   */
  void init(PinotConfiguration config);

  /**
   * Retrieve secret by key.
   *
   * @param secretKey Key/path to secret (provider-specific format)
   * @return Secret value (password, token, etc.)
   * @throws SecretException if secret cannot be retrieved
   */
  String getSecret(String secretKey) throws SecretException;

  /**
   * Retrieve secret with caching (TTL-based).
   *
   * @param secretKey Key/path to secret
   * @param ttlMs Time-to-live in milliseconds for cached value
   * @return Secret value
   * @throws SecretException if secret cannot be retrieved
   */
  String getSecretCached(String secretKey, long ttlMs) throws SecretException;

  /**
   * Subscribe to secret rotation notifications.
   * Implementations should invoke the callback when a secret is rotated.
   *
   * @param secretKey Key/path to secret to monitor
   * @param callback Callback to invoke on rotation
   */
  void subscribeToRotation(String secretKey, SecretRotationCallback callback);

  /**
   * Close resources and cleanup.
   */
  void close();
}
