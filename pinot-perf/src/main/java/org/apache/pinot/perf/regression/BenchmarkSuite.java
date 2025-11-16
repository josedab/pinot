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
package org.apache.pinot.perf.regression;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;


/**
 * Annotation to categorize benchmarks into suites.
 *
 * <p>This allows selective execution of benchmarks based on context:
 * <ul>
 *   <li><b>pr-critical</b>: Critical benchmarks that run on every PR (fast subset)</li>
 *   <li><b>nightly</b>: All benchmarks including long-running ones (comprehensive)</li>
 *   <li><b>custom</b>: Custom benchmark suites for specific testing scenarios</li>
 * </ul>
 *
 * <p>Example usage:
 * <pre>
 * {@code
 * @BenchmarkSuite(suite = "pr-critical")
 * @State(Scope.Benchmark)
 * public class BenchmarkDictionaryLookup {
 *     // Benchmark methods...
 * }
 * }
 * </pre>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface BenchmarkSuite {
  /**
   * The suite name(s) this benchmark belongs to.
   *
   * @return array of suite names
   */
  String[] suite() default {"nightly"};

  /**
   * Optional description of this benchmark's purpose.
   *
   * @return description text
   */
  String description() default "";
}
