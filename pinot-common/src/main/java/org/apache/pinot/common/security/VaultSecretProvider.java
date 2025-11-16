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

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.pinot.spi.env.PinotConfiguration;
import org.apache.pinot.spi.security.SecretException;
import org.apache.pinot.spi.security.SecretProvider;
import org.apache.pinot.spi.security.SecretRotationCallback;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * HashiCorp Vault secret provider.
 *
 * This is a skeleton implementation that demonstrates the pattern.
 * In a real deployment, this would use the official Vault client library.
 *
 * Configuration:
 * - pinot.security.secret.vault.address: Vault server address (e.g., https://vault.example.com:8200)
 * - pinot.security.secret.vault.token: Vault authentication token
 * - pinot.security.secret.vault.namespace: Vault namespace (optional)
 * - pinot.security.secret.vault.cache.ttl.sec: Cache TTL in seconds (default: 300)
 *
 * Note: This implementation requires adding the Vault client library as a dependency:
 * <dependency>
 *   <groupId>com.bettercloud</groupId>
 *   <artifactId>vault-java-driver</artifactId>
 * </dependency>
 */
public class VaultSecretProvider implements SecretProvider {
  private static final Logger LOGGER = LoggerFactory.getLogger(VaultSecretProvider.class);

  private String _vaultAddress;
  private String _vaultToken;
  private String _vaultNamespace;
  private Cache<String, String> _cache;
  private ScheduledExecutorService _rotationExecutor;

  @Override
  public void init(PinotConfiguration config) {
    _vaultAddress = config.getProperty("pinot.security.secret.vault.address");
    _vaultToken = config.getProperty("pinot.security.secret.vault.token");
    _vaultNamespace = config.getProperty("pinot.security.secret.vault.namespace");

    if (_vaultAddress == null || _vaultToken == null) {
      throw new IllegalArgumentException(
          "Missing required Vault configuration: vault.address and vault.token");
    }

    int cacheTtlSec = config.getProperty("pinot.security.secret.vault.cache.ttl.sec", 300);
    _cache = CacheBuilder.newBuilder()
        .expireAfterWrite(cacheTtlSec, TimeUnit.SECONDS)
        .build();

    _rotationExecutor = Executors.newScheduledThreadPool(1);

    LOGGER.info("Initialized Vault secret provider for address: {}", _vaultAddress);
  }

  @Override
  public String getSecret(String secretKey) throws SecretException {
    /*
     * Real implementation would use Vault client:
     *
     * try {
     *   VaultConfig vaultConfig = new VaultConfig()
     *       .address(_vaultAddress)
     *       .token(_vaultToken)
     *       .build();
     *
     *   Vault vault = new Vault(vaultConfig);
     *   LogicalResponse response = vault.logical().read(secretKey);
     *   return response.getData().get("value");
     * } catch (VaultException e) {
     *   throw new SecretException("Failed to fetch secret from Vault: " + secretKey, e);
     * }
     */

    // Placeholder implementation
    throw new SecretException(
        "VaultSecretProvider requires the Vault client library. "
            + "Add com.bettercloud:vault-java-driver to dependencies.");
  }

  @Override
  public String getSecretCached(String secretKey, long ttlMs) throws SecretException {
    try {
      return _cache.get(secretKey, () -> getSecret(secretKey));
    } catch (Exception e) {
      if (e.getCause() instanceof SecretException) {
        throw (SecretException) e.getCause();
      }
      throw new SecretException("Failed to retrieve cached secret: " + secretKey, e);
    }
  }

  @Override
  public void subscribeToRotation(String secretKey, SecretRotationCallback callback) {
    // Poll Vault for secret changes every 60 seconds
    _rotationExecutor.scheduleAtFixedRate(() -> {
      try {
        String newValue = getSecret(secretKey);
        String cachedValue = _cache.getIfPresent(secretKey);

        if (cachedValue != null && !cachedValue.equals(newValue)) {
          LOGGER.info("Detected secret rotation for key: {}", secretKey);
          callback.onSecretRotated(secretKey, newValue);
          _cache.put(secretKey, newValue);
        }
      } catch (SecretException e) {
        LOGGER.error("Failed to check secret rotation for key: {}", secretKey, e);
      }
    }, 60, 60, TimeUnit.SECONDS);
  }

  @Override
  public void close() {
    if (_rotationExecutor != null) {
      _rotationExecutor.shutdown();
      try {
        _rotationExecutor.awaitTermination(5, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        LOGGER.warn("Interrupted while shutting down rotation executor", e);
      }
    }

    if (_cache != null) {
      _cache.invalidateAll();
    }
  }
}
