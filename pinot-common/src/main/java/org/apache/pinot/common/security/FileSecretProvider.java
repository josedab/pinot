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
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.apache.pinot.spi.env.PinotConfiguration;
import org.apache.pinot.spi.security.SecretException;
import org.apache.pinot.spi.security.SecretProvider;
import org.apache.pinot.spi.security.SecretRotationCallback;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * File-based secret provider for development and testing.
 * Reads secrets from a properties file on disk.
 *
 * Configuration:
 * - pinot.security.secret.file.path: Path to properties file containing secrets
 */
public class FileSecretProvider implements SecretProvider {
  private static final Logger LOGGER = LoggerFactory.getLogger(FileSecretProvider.class);
  private static final String FILE_PATH_CONFIG = "pinot.security.secret.file.path";

  private Properties _secrets;
  private Cache<String, String> _cache;

  @Override
  public void init(PinotConfiguration config) {
    String filePath = config.getProperty(FILE_PATH_CONFIG);
    if (filePath == null) {
      throw new IllegalArgumentException("Missing required configuration: " + FILE_PATH_CONFIG);
    }

    try {
      Path path = Paths.get(filePath);
      _secrets = new Properties();
      _secrets.load(Files.newInputStream(path));
      LOGGER.info("Loaded {} secrets from file: {}", _secrets.size(), filePath);
    } catch (IOException e) {
      throw new RuntimeException("Failed to load secrets from file: " + filePath, e);
    }

    int cacheTtlSec = config.getProperty("pinot.security.secret.file.cache.ttl.sec", 300);
    _cache = CacheBuilder.newBuilder()
        .expireAfterWrite(cacheTtlSec, TimeUnit.SECONDS)
        .build();
  }

  @Override
  public String getSecret(String secretKey) throws SecretException {
    String value = _secrets.getProperty(secretKey);
    if (value == null) {
      throw new SecretException("Secret not found: " + secretKey);
    }
    return value;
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
    // File-based provider doesn't support rotation notifications
    LOGGER.warn("Secret rotation not supported for file-based provider");
  }

  @Override
  public void close() {
    if (_cache != null) {
      _cache.invalidateAll();
    }
  }
}
