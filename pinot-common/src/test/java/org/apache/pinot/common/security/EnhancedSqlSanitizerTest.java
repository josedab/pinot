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

import org.apache.pinot.spi.security.SqlInjectionException;
import org.testng.annotations.Test;

import static org.testng.Assert.*;


public class EnhancedSqlSanitizerTest {

  @Test
  public void testValidQuery() {
    String sql = "SELECT * FROM users WHERE id = 123";
    String result = EnhancedSqlSanitizer.sanitizeSql(sql);
    assertEquals(result, sql);
  }

  @Test
  public void testTrimWhitespace() {
    String sql = "SELECT * FROM users   ";
    String result = EnhancedSqlSanitizer.sanitizeSql(sql);
    assertEquals(result, "SELECT * FROM users");
  }

  @Test(expectedExceptions = SqlInjectionException.class)
  public void testUnionInjection() {
    String sql = "SELECT * FROM users UNION SELECT * FROM passwords";
    EnhancedSqlSanitizer.sanitizeSql(sql);
  }

  @Test(expectedExceptions = SqlInjectionException.class)
  public void testStackedQueries() {
    String sql = "SELECT * FROM users; DROP TABLE users";
    EnhancedSqlSanitizer.sanitizeSql(sql);
  }

  @Test(expectedExceptions = SqlInjectionException.class)
  public void testSqlComment() {
    String sql = "SELECT * FROM users -- WHERE id = 1";
    EnhancedSqlSanitizer.sanitizeSql(sql);
  }

  @Test(expectedExceptions = SqlInjectionException.class)
  public void testUnbalancedQuotes() {
    String sql = "SELECT * FROM users WHERE name = 'John";
    EnhancedSqlSanitizer.sanitizeSql(sql);
  }

  @Test(expectedExceptions = SqlInjectionException.class)
  public void testUnbalancedParentheses() {
    String sql = "SELECT * FROM users WHERE (id = 1";
    EnhancedSqlSanitizer.sanitizeSql(sql);
  }

  @Test
  public void testBalancedQuotesInString() {
    String sql = "SELECT * FROM users WHERE name = 'John O''Brien'";
    String result = EnhancedSqlSanitizer.sanitizeSql(sql);
    assertNotNull(result);
  }

  @Test(expectedExceptions = SqlInjectionException.class)
  public void testTautology() {
    String sql = "SELECT * FROM users WHERE id = 1 OR 1=1";
    EnhancedSqlSanitizer.sanitizeSql(sql);
  }

  @Test
  public void testRemoveComments() {
    String sql = "SELECT * FROM users -- comment\nWHERE id = 1";
    String result = EnhancedSqlSanitizer.removeComments(sql);
    assertFalse(result.contains("--"));
  }

  @Test
  public void testNullAndEmpty() {
    assertNull(EnhancedSqlSanitizer.sanitizeSql(null));
    assertEquals(EnhancedSqlSanitizer.sanitizeSql(""), "");
  }
}
