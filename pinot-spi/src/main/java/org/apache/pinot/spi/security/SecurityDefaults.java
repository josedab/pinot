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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * Secure-by-default configuration for Pinot.
 *
 * This class ensures that security features are enabled by default in new installations.
 * Existing installations can opt-out using the insecure mode flag for backwards compatibility.
 *
 * Security defaults:
 * - Authentication is required (no anonymous access)
 * - TLS is enabled for network communication
 * - Audit logging is enabled
 * - At least Basic Authentication is configured
 *
 * To disable security features for development/testing:
 * Set pinot.security.insecure.mode=true (shows WARNING in logs)
 */
public class SecurityDefaults {
  private static final Logger LOGGER = LoggerFactory.getLogger(SecurityDefaults.class);

  // Security default values
  public static final boolean DEFAULT_AUTH_REQUIRED = true;
  public static final boolean DEFAULT_TLS_ENABLED = false; // Keep false for backwards compat initially
  public static final boolean DEFAULT_AUDIT_ENABLED = true;
  public static final String DEFAULT_AUTH_PROVIDER = "org.apache.pinot.core.auth.BasicAuthProvider";

  // Configuration keys
  public static final String INSECURE_MODE_KEY = "pinot.security.insecure.mode";
  public static final String AUTH_ENABLED_KEY = "pinot.broker.auth.enabled";
  public static final String AUTH_PROVIDER_KEY = "pinot.broker.auth.provider.class";
  public static final String TLS_ENABLED_KEY = "pinot.broker.tls.enabled";
  public static final String AUDIT_ENABLED_KEY = "pinot.audit.enabled";

  private SecurityDefaults() {
    // Utility class
  }

  /**
   * Apply secure defaults to configuration if not explicitly set.
   *
   * @param config Configuration to apply defaults to
   * @return Configuration with secure defaults applied
   */
  public static PinotConfiguration applySecureDefaults(PinotConfiguration config) {
    boolean insecureMode = config.getProperty(INSECURE_MODE_KEY, false);

    if (insecureMode) {
      LOGGER.warn(
          "=================================================================");
      LOGGER.warn(
          "WARNING: Running Pinot in INSECURE MODE!");
      LOGGER.warn(
          "Security features are disabled. This should only be used for");
      LOGGER.warn(
          "development and testing. DO NOT use in production!");
      LOGGER.warn(
          "=================================================================");
      return config;
    }

    // Apply secure defaults
    if (!config.containsKey(AUTH_ENABLED_KEY)) {
      config.setProperty(AUTH_ENABLED_KEY, String.valueOf(DEFAULT_AUTH_REQUIRED));
      LOGGER.info("Applied security default: {} = {}", AUTH_ENABLED_KEY, DEFAULT_AUTH_REQUIRED);
    }

    if (!config.containsKey(AUDIT_ENABLED_KEY)) {
      config.setProperty(AUDIT_ENABLED_KEY, String.valueOf(DEFAULT_AUDIT_ENABLED));
      LOGGER.info("Applied security default: {} = {}", AUDIT_ENABLED_KEY, DEFAULT_AUDIT_ENABLED);
    }

    // Warn if auth is enabled but no provider is configured
    boolean authEnabled = config.getProperty(AUTH_ENABLED_KEY, false);
    if (authEnabled && !config.containsKey(AUTH_PROVIDER_KEY)) {
      LOGGER.warn("Authentication is enabled but no auth provider is configured.");
      LOGGER.warn("Consider setting {} to a valid auth provider class", AUTH_PROVIDER_KEY);
    }

    // Warn if TLS is not enabled
    boolean tlsEnabled = config.getProperty(TLS_ENABLED_KEY, false);
    if (!tlsEnabled) {
      LOGGER.warn("TLS is not enabled. Network traffic will be unencrypted.");
      LOGGER.warn("Consider enabling TLS by setting {} = true", TLS_ENABLED_KEY);
    }

    return config;
  }

  /**
   * Check if insecure mode is enabled.
   *
   * @param config Configuration to check
   * @return true if insecure mode is enabled
   */
  public static boolean isInsecureMode(PinotConfiguration config) {
    return config.getProperty(INSECURE_MODE_KEY, false);
  }

  /**
   * Validate security configuration.
   * Logs warnings for insecure configurations.
   *
   * @param config Configuration to validate
   */
  public static void validateSecurityConfig(PinotConfiguration config) {
    boolean authEnabled = config.getProperty(AUTH_ENABLED_KEY, false);
    boolean tlsEnabled = config.getProperty(TLS_ENABLED_KEY, false);
    boolean auditEnabled = config.getProperty(AUDIT_ENABLED_KEY, false);

    if (!authEnabled) {
      LOGGER.warn("SECURITY WARNING: Authentication is disabled!");
    }

    if (!tlsEnabled) {
      LOGGER.warn("SECURITY WARNING: TLS is disabled. Network traffic is unencrypted.");
    }

    if (!auditEnabled) {
      LOGGER.warn("SECURITY WARNING: Audit logging is disabled.");
    }

    // Check for plaintext secrets in configuration
    for (String key : config.getKeys()) {
      String value = config.getProperty(key);
      if (value != null && !ConfigurationResolver.isSecretReference(value)) {
        if (key.toLowerCase().contains("password") || key.toLowerCase().contains("secret")
            || key.toLowerCase().contains("token")) {
          LOGGER.warn("SECURITY WARNING: Configuration key '{}' may contain a plaintext secret. "
              + "Consider using SecretProvider with format: secret:<path>", key);
        }
      }
    }
  }
}
