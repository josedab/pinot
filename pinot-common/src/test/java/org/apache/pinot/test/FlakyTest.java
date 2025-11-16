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

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;


/**
 * Annotation to mark known flaky tests that intermittently fail.
 * Flaky tests should:
 * - Document the reason for flakiness
 * - Reference a JIRA ticket for tracking the fix
 * - Be configured with automatic retry in CI
 *
 * Tests marked as flaky will be:
 * - Automatically retried up to 3 times
 * - Tracked separately in test reports
 * - Excluded from blocking CI in some configurations
 *
 * Usage:
 * <pre>
 * {@code
 * @Test
 * @FlakyTest(reason = "Timing dependent on GC", jiraTicket = "PINOT-1234")
 * public void testRealtimeConsumption() {
 *   // Known flaky test
 * }
 * }
 * </pre>
 *
 * NOTE: This annotation should be temporary. Flaky tests should be fixed or removed.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface FlakyTest {
  /**
   * Reason why this test is flaky.
   */
  String reason();

  /**
   * JIRA ticket tracking the fix for this flaky test.
   */
  String jiraTicket() default "";
}
