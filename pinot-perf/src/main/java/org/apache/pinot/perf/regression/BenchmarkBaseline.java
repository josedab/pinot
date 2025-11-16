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

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;


/**
 * Represents a baseline of benchmark results for a specific commit.
 */
public class BenchmarkBaseline {
  private final String _commit;
  private final String _timestamp;
  private final String _jvm;
  private final List<BenchmarkResult> _benchmarks;

  @JsonCreator
  public BenchmarkBaseline(@JsonProperty("commit") String commit,
      @JsonProperty("timestamp") String timestamp,
      @JsonProperty("jvm") String jvm,
      @JsonProperty("benchmarks") List<BenchmarkResult> benchmarks) {
    _commit = commit;
    _timestamp = timestamp;
    _jvm = jvm;
    _benchmarks = benchmarks;
  }

  @JsonProperty("commit")
  public String getCommit() {
    return _commit;
  }

  @JsonProperty("timestamp")
  public String getTimestamp() {
    return _timestamp;
  }

  @JsonProperty("jvm")
  public String getJvm() {
    return _jvm;
  }

  @JsonProperty("benchmarks")
  public List<BenchmarkResult> getBenchmarks() {
    return _benchmarks;
  }

  /**
   * Finds a benchmark result by name and parameters.
   *
   * @param name the benchmark name
   * @return the matching benchmark result, or null if not found
   */
  public BenchmarkResult findBenchmark(String name) {
    for (BenchmarkResult result : _benchmarks) {
      if (result.getName().equals(name)) {
        return result;
      }
    }
    return null;
  }

  @Override
  public String toString() {
    return "BenchmarkBaseline{"
        + "commit='" + _commit + '\''
        + ", timestamp='" + _timestamp + '\''
        + ", jvm='" + _jvm + '\''
        + ", benchmarks=" + _benchmarks.size()
        + '}';
  }
}
