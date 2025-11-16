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
import org.testng.annotations.Test;

import static org.testng.Assert.*;


public class ConfigurationResolverTest {

  @Test
  public void testResolvePlainValue() {
    ConfigurationResolver resolver = new ConfigurationResolver(null);
    String result = resolver.resolveValue("plaintext-password");
    assertEquals(result, "plaintext-password");
  }

  @Test
  public void testResolveWithMockSecretProvider() throws SecretException {
    SecretProvider mockProvider = new SecretProvider() {
      @Override
      public void init(PinotConfiguration config) {
      }

      @Override
      public String getSecret(String secretKey) throws SecretException {
        if ("database/password".equals(secretKey)) {
          return "actual-secret-value";
        }
        throw new SecretException("Secret not found: " + secretKey);
      }

      @Override
      public String getSecretCached(String secretKey, long ttlMs) throws SecretException {
        return getSecret(secretKey);
      }

      @Override
      public void subscribeToRotation(String secretKey, SecretRotationCallback callback) {
      }

      @Override
      public void close() {
      }
    };

    ConfigurationResolver resolver = new ConfigurationResolver(mockProvider);
    String result = resolver.resolveValue("secret:database/password");
    assertEquals(result, "actual-secret-value");
  }

  @Test
  public void testIsSecretReference() {
    assertTrue(ConfigurationResolver.isSecretReference("secret:path/to/secret"));
    assertFalse(ConfigurationResolver.isSecretReference("plaintext"));
    assertFalse(ConfigurationResolver.isSecretReference(null));
  }

  @Test(expectedExceptions = IllegalStateException.class)
  public void testResolveSecretWithoutProvider() {
    ConfigurationResolver resolver = new ConfigurationResolver(null);
    resolver.resolveValue("secret:database/password");
  }

  @Test
  public void testResolveNullValue() {
    ConfigurationResolver resolver = new ConfigurationResolver(null);
    assertNull(resolver.resolveValue(null));
  }
}
