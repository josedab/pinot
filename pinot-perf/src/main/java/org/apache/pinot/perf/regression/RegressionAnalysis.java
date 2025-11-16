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


/**
 * Represents the analysis result of comparing two benchmark results.
 */
public class RegressionAnalysis {
  private final double _percentChange;
  private final double _pValue;
  private final RegressionSeverity _severity;

  @JsonCreator
  public RegressionAnalysis(@JsonProperty("percentChange") double percentChange,
      @JsonProperty("pValue") double pValue,
      @JsonProperty("severity") RegressionSeverity severity) {
    _percentChange = percentChange;
    _pValue = pValue;
    _severity = severity;
  }

  @JsonProperty("percentChange")
  public double getPercentChange() {
    return _percentChange;
  }

  @JsonProperty("pValue")
  public double getPValue() {
    return _pValue;
  }

  @JsonProperty("severity")
  public RegressionSeverity getSeverity() {
    return _severity;
  }

  public boolean isSignificant() {
    return _pValue <= 0.05;
  }

  public boolean isRegression() {
    return _percentChange > 0 && isSignificant();
  }

  public boolean isImprovement() {
    return _percentChange < 0 && isSignificant();
  }

  @Override
  public String toString() {
    return String.format("RegressionAnalysis{percentChange=%.2f%%, pValue=%.4f, severity=%s}",
        _percentChange, _pValue, _severity);
  }
}
