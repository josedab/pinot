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

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.apache.pinot.spi.env.PinotConfiguration;
import org.apache.pinot.spi.security.SecretException;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import static org.testng.Assert.*;


public class FileSecretProviderTest {

  private File _testFile;
  private FileSecretProvider _provider;

  @BeforeClass
  public void setUp() throws IOException {
    // Create temporary secrets file
    _testFile = File.createTempFile("secrets", ".properties");
    try (FileWriter writer = new FileWriter(_testFile)) {
      writer.write("database.password=secret123\n");
      writer.write("api.token=token456\n");
    }

    // Initialize provider
    Map<String, Object> config = new HashMap<>();
    config.put("pinot.security.secret.file.path", _testFile.getAbsolutePath());
    _provider = new FileSecretProvider();
    _provider.init(new PinotConfiguration(config));
  }

  @AfterClass
  public void tearDown() {
    if (_provider != null) {
      _provider.close();
    }
    if (_testFile != null && _testFile.exists()) {
      _testFile.delete();
    }
  }

  @Test
  public void testGetSecret() throws SecretException {
    String password = _provider.getSecret("database.password");
    assertEquals(password, "secret123");

    String token = _provider.getSecret("api.token");
    assertEquals(token, "token456");
  }

  @Test(expectedExceptions = SecretException.class)
  public void testGetNonexistentSecret() throws SecretException {
    _provider.getSecret("nonexistent.key");
  }

  @Test
  public void testGetSecretCached() throws SecretException {
    String password1 = _provider.getSecretCached("database.password", 60000);
    String password2 = _provider.getSecretCached("database.password", 60000);
    assertEquals(password1, password2);
    assertEquals(password1, "secret123");
  }
}
