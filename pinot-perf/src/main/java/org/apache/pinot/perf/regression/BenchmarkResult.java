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
import java.util.Map;
import java.util.Objects;


/**
 * Represents a single benchmark result with all relevant metrics.
 */
public class BenchmarkResult {
  private final String _name;
  private final Map<String, String> _params;
  private final String _mode;
  private final double _score;
  private final String _unit;
  private final double _error;
  private final int _numMeasurements;

  @JsonCreator
  public BenchmarkResult(@JsonProperty("name") String name,
      @JsonProperty("params") Map<String, String> params,
      @JsonProperty("mode") String mode,
      @JsonProperty("score") double score,
      @JsonProperty("unit") String unit,
      @JsonProperty("error") double error,
      @JsonProperty("numMeasurements") int numMeasurements) {
    _name = name;
    _params = params;
    _mode = mode;
    _score = score;
    _unit = unit;
    _error = error;
    _numMeasurements = numMeasurements;
  }

  @JsonProperty("name")
  public String getName() {
    return _name;
  }

  @JsonProperty("params")
  public Map<String, String> getParams() {
    return _params;
  }

  @JsonProperty("mode")
  public String getMode() {
    return _mode;
  }

  @JsonProperty("score")
  public double getScore() {
    return _score;
  }

  @JsonProperty("unit")
  public String getUnit() {
    return _unit;
  }

  @JsonProperty("error")
  public double getError() {
    return _error;
  }

  @JsonProperty("numMeasurements")
  public int getNumMeasurements() {
    return _numMeasurements;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    BenchmarkResult that = (BenchmarkResult) o;
    return Double.compare(that._score, _score) == 0 && Double.compare(that._error, _error) == 0
        && _numMeasurements == that._numMeasurements && Objects.equals(_name, that._name) && Objects.equals(
        _params, that._params) && Objects.equals(_mode, that._mode) && Objects.equals(_unit, that._unit);
  }

  @Override
  public int hashCode() {
    return Objects.hash(_name, _params, _mode, _score, _unit, _error, _numMeasurements);
  }

  @Override
  public String toString() {
    return "BenchmarkResult{"
        + "name='" + _name + '\''
        + ", params=" + _params
        + ", mode='" + _mode + '\''
        + ", score=" + _score
        + ", unit='" + _unit + '\''
        + ", error=" + _error
        + ", numMeasurements=" + _numMeasurements
        + '}';
  }
}
