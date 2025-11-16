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
 * Annotation to mark integration tests that require a full or partial Pinot cluster.
 * Integration tests typically:
 * - Start controller, broker, and/or server components
 * - Require ZooKeeper or other external dependencies
 * - Test end-to-end functionality
 * - Take longer to execute (seconds to minutes)
 *
 * Usage:
 * <pre>
 * {@code
 * @Test
 * @IntegrationTest
 * public void testClusterQuery() {
 *   // Full cluster test
 * }
 * }
 * </pre>
 *
 * Run integration tests with:
 * mvn verify -Pintegration-tests
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface IntegrationTest {
}
