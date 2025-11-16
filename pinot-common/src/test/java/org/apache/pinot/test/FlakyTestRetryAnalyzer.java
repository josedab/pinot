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
package org.apache.pinot.test;

import java.lang.reflect.Method;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.IRetryAnalyzer;
import org.testng.ITestResult;


/**
 * TestNG retry analyzer for tests marked with {@link FlakyTest} annotation.
 * Automatically retries flaky tests up to MAX_RETRY times before failing.
 *
 * <p>To enable globally, add to testng.xml:
 * <pre>
 * {@code
 * <suite name="Pinot Tests">
 *   <listeners>
 *     <listener class-name="org.apache.pinot.test.FlakyTestRetryAnalyzer"/>
 *   </listeners>
 * </suite>
 * }
 * </pre>
 *
 * <p>Or configure per test:
 * <pre>
 * {@code
 * @Test(retryAnalyzer = FlakyTestRetryAnalyzer.class)
 * @FlakyTest(reason = "Timing dependent")
 * public void testFlaky() {
 *   // test code
 * }
 * }
 * </pre>
 */
public class FlakyTestRetryAnalyzer implements IRetryAnalyzer {
  private static final Logger LOGGER = LoggerFactory.getLogger(FlakyTestRetryAnalyzer.class);
  private static final int MAX_RETRY = 3;

  private int _retryCount = 0;

  @Override
  public boolean retry(ITestResult result) {
    Method method = result.getMethod().getConstructorOrMethod().getMethod();
    if (method == null) {
      return false;
    }

    FlakyTest annotation = method.getAnnotation(FlakyTest.class);
    if (annotation == null) {
      // Check if class is annotated
      annotation = method.getDeclaringClass().getAnnotation(FlakyTest.class);
    }

    if (annotation != null && _retryCount < MAX_RETRY) {
      _retryCount++;
      LOGGER.warn("Retrying flaky test: {} (attempt {}/{}). Reason: {}{}",
          method.getName(),
          _retryCount,
          MAX_RETRY,
          annotation.reason(),
          annotation.jiraTicket().isEmpty() ? "" : ", JIRA: " + annotation.jiraTicket());
      return true;
    }

    if (_retryCount >= MAX_RETRY) {
      LOGGER.error("Flaky test {} failed after {} retries", method.getName(), MAX_RETRY);
    }

    return false;
  }

  /**
   * Get the current retry count (useful for testing).
   */
  public int getRetryCount() {
    return _retryCount;
  }
}
