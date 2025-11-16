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

import javax.annotation.Nullable;


/**
 * Resolves configuration values that may contain secret references.
 * Supports the format: secret:&lt;path&gt;
 *
 * Example:
 * - "secret:database/password" -> resolves to actual password from SecretProvider
 * - "plaintext-value" -> returns as-is
 */
public class ConfigurationResolver {
  private static final String SECRET_PREFIX = "secret:";
  private static final long DEFAULT_CACHE_TTL_MS = 300000; // 5 minutes

  private final SecretProvider _secretProvider;

  public ConfigurationResolver(@Nullable SecretProvider secretProvider) {
    _secretProvider = secretProvider;
  }

  /**
   * Resolve a configuration value, fetching from SecretProvider if it starts with "secret:".
   *
   * @param value The configuration value to resolve
   * @return The resolved value (secret or plain text)
   */
  public String resolveValue(String value) {
    if (value == null) {
      return null;
    }

    if (value.startsWith(SECRET_PREFIX)) {
      if (_secretProvider == null) {
        throw new IllegalStateException(
            "Configuration contains secret reference but no SecretProvider is configured: " + value);
      }

      String secretKey = value.substring(SECRET_PREFIX.length());
      try {
        return _secretProvider.getSecretCached(secretKey, DEFAULT_CACHE_TTL_MS);
      } catch (SecretException e) {
        throw new RuntimeException("Failed to resolve secret: " + secretKey, e);
      }
    }

    return value;
  }

  /**
   * Check if a value is a secret reference.
   *
   * @param value The value to check
   * @return true if the value starts with "secret:"
   */
  public static boolean isSecretReference(String value) {
    return value != null && value.startsWith(SECRET_PREFIX);
  }
}
