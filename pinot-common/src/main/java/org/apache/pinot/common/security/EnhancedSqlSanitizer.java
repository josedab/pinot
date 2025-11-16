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

import java.util.regex.Pattern;
import org.apache.pinot.spi.security.SqlInjectionException;


/**
 * Enhanced SQL sanitizer with comprehensive injection prevention.
 *
 * This sanitizer implements multiple layers of defense against SQL injection:
 * 1. Pattern-based detection of malicious SQL constructs
 * 2. Quote balance validation
 * 3. Comment detection and removal
 * 4. Suspicious keyword detection
 *
 * Note: This is a defense-in-depth measure. The primary defense should be
 * parameterized queries. This sanitizer provides an additional safety net.
 */
public class EnhancedSqlSanitizer {

  // Patterns for detecting SQL injection attempts
  private static final Pattern[] INJECTION_PATTERNS = {
      // Stacked queries (semicolon followed by dangerous keywords)
      Pattern.compile(".*;\\s*(DROP|DELETE|UPDATE|INSERT|ALTER|CREATE|TRUNCATE)\\s+.*",
          Pattern.CASE_INSENSITIVE | Pattern.DOTALL),

      // UNION-based injection
      Pattern.compile(".*UNION\\s+(ALL\\s+)?SELECT.*", Pattern.CASE_INSENSITIVE | Pattern.DOTALL),

      // SQL comments (often used to bypass filters)
      Pattern.compile(".*--.*"),
      Pattern.compile(".*\\/\\*.*\\*\\/.*", Pattern.DOTALL),
      Pattern.compile(".*#.*"),  // MySQL-style comment

      // Database-specific dangerous commands
      Pattern.compile(".*xp_cmdshell.*", Pattern.CASE_INSENSITIVE),  // SQL Server
      Pattern.compile(".*EXEC(UTE)?\\s*\\(.*", Pattern.CASE_INSENSITIVE),  // Dynamic SQL
      Pattern.compile(".*sp_executesql.*", Pattern.CASE_INSENSITIVE),  // SQL Server

      // Information schema access (can leak sensitive data)
      Pattern.compile(".*information_schema.*", Pattern.CASE_INSENSITIVE),
      Pattern.compile(".*sys\\..*", Pattern.CASE_INSENSITIVE),

      // Tautologies (always-true conditions)
      Pattern.compile(".*('|\")?\\s*OR\\s*('|\")?(1|'1'|\"1\")\\s*=\\s*('|\")?(1|'1'|\"1\").*",
          Pattern.CASE_INSENSITIVE),
      Pattern.compile(".*('|\")?\\s*OR\\s*('|\")?1\\s*--.*", Pattern.CASE_INSENSITIVE),

      // Sleep/delay attacks (time-based blind SQL injection)
      Pattern.compile(".*;\\s*WAITFOR\\s+DELAY.*", Pattern.CASE_INSENSITIVE),
      Pattern.compile(".*SLEEP\\s*\\(.*", Pattern.CASE_INSENSITIVE),
      Pattern.compile(".*BENCHMARK\\s*\\(.*", Pattern.CASE_INSENSITIVE)
  };

  // Maximum allowed SQL length (to prevent DoS)
  private static final int MAX_SQL_LENGTH = 1_000_000; // 1 MB

  private EnhancedSqlSanitizer() {
    // Utility class
  }

  /**
   * Sanitize and validate SQL query for potential injection attacks.
   *
   * @param sql SQL query to sanitize
   * @return Sanitized SQL query
   * @throws SqlInjectionException if potentially malicious SQL is detected
   */
  public static String sanitizeSql(String sql) {
    if (sql == null || sql.isEmpty()) {
      return sql;
    }

    // Check length to prevent DoS
    if (sql.length() > MAX_SQL_LENGTH) {
      throw new SqlInjectionException(
          "SQL query exceeds maximum allowed length: " + sql.length() + " > " + MAX_SQL_LENGTH);
    }

    // Remove trailing whitespace (original functionality)
    sql = sql.trim();

    // Check for injection patterns
    for (Pattern pattern : INJECTION_PATTERNS) {
      if (pattern.matcher(sql).matches()) {
        throw new SqlInjectionException(
            "Potentially malicious SQL detected. Pattern matched: " + pattern.pattern());
      }
    }

    // Validate balanced quotes
    if (!hasBalancedQuotes(sql)) {
      throw new SqlInjectionException("Unbalanced quotes detected in SQL query");
    }

    // Validate balanced parentheses
    if (!hasBalancedParentheses(sql)) {
      throw new SqlInjectionException("Unbalanced parentheses detected in SQL query");
    }

    return sql;
  }

  /**
   * Check if the SQL has balanced single and double quotes.
   *
   * @param sql SQL to check
   * @return true if quotes are balanced
   */
  private static boolean hasBalancedQuotes(String sql) {
    int singleQuotes = 0;
    int doubleQuotes = 0;
    boolean inEscape = false;

    for (int i = 0; i < sql.length(); i++) {
      char c = sql.charAt(i);

      if (inEscape) {
        inEscape = false;
        continue;
      }

      if (c == '\\') {
        inEscape = true;
        continue;
      }

      if (c == '\'') {
        singleQuotes++;
      } else if (c == '"') {
        doubleQuotes++;
      }
    }

    return singleQuotes % 2 == 0 && doubleQuotes % 2 == 0;
  }

  /**
   * Check if the SQL has balanced parentheses.
   *
   * @param sql SQL to check
   * @return true if parentheses are balanced
   */
  private static boolean hasBalancedParentheses(String sql) {
    int depth = 0;
    boolean inString = false;
    char stringChar = 0;

    for (int i = 0; i < sql.length(); i++) {
      char c = sql.charAt(i);

      // Track if we're inside a string literal
      if ((c == '\'' || c == '"') && (i == 0 || sql.charAt(i - 1) != '\\')) {
        if (!inString) {
          inString = true;
          stringChar = c;
        } else if (c == stringChar) {
          inString = false;
        }
      }

      // Only count parentheses outside of string literals
      if (!inString) {
        if (c == '(') {
          depth++;
        } else if (c == ')') {
          depth--;
          if (depth < 0) {
            return false; // More closing than opening
          }
        }
      }
    }

    return depth == 0;
  }

  /**
   * Remove SQL comments from a query.
   * This is useful for additional sanitization.
   *
   * @param sql SQL query
   * @return SQL with comments removed
   */
  public static String removeComments(String sql) {
    if (sql == null || sql.isEmpty()) {
      return sql;
    }

    // Remove single-line comments (-- and #)
    sql = sql.replaceAll("--[^\n]*", "");
    sql = sql.replaceAll("#[^\n]*", "");

    // Remove multi-line comments (/* */)
    sql = sql.replaceAll("/\\*.*?\\*/", "");

    return sql.trim();
  }
}
