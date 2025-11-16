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

import org.apache.commons.math3.distribution.TDistribution;


/**
 * Detects performance regressions by comparing benchmark results using statistical analysis.
 *
 * <p>This class uses Welch's t-test to determine if the difference between two benchmark
 * results is statistically significant, and classifies the severity based on percentage change.
 */
public class RegressionDetector {
  private static final double SIGNIFICANCE_LEVEL = 0.05;
  private static final double MINOR_THRESHOLD = 10.0;
  private static final double WARNING_THRESHOLD = 20.0;

  /**
   * Analyzes the difference between current and baseline benchmark results.
   *
   * @param current the current benchmark result
   * @param baseline the baseline benchmark result to compare against
   * @return a RegressionAnalysis containing the statistical analysis
   */
  public RegressionAnalysis analyze(BenchmarkResult current, BenchmarkResult baseline) {
    double currentScore = current.getScore();
    double baselineScore = baseline.getScore();

    // Calculate percentage change
    double percentChange = ((currentScore - baselineScore) / baselineScore) * 100.0;

    // Statistical significance test (t-test)
    double pValue = calculatePValue(current, baseline);

    // Determine severity
    RegressionSeverity severity = determineSeverity(percentChange, pValue);

    return new RegressionAnalysis(percentChange, pValue, severity);
  }

  /**
   * Performs Welch's t-test for unequal variances to determine if the difference
   * between two benchmark results is statistically significant.
   *
   * @param a first benchmark result
   * @param b second benchmark result
   * @return p-value indicating the probability that the difference is due to chance
   */
  private double calculatePValue(BenchmarkResult a, BenchmarkResult b) {
    double meanA = a.getScore();
    double meanB = b.getScore();

    // Use error as standard deviation estimate
    double stdA = a.getError();
    double stdB = b.getError();

    // Variance is standard deviation squared
    double varA = stdA * stdA;
    double varB = stdB * stdB;

    int nA = Math.max(a.getNumMeasurements(), 2); // Ensure at least 2 measurements
    int nB = Math.max(b.getNumMeasurements(), 2);

    // Calculate t-statistic
    double pooledStdError = Math.sqrt(varA / nA + varB / nB);

    // Avoid division by zero
    if (pooledStdError < 1e-10) {
      // If error is essentially zero, return based on whether means are different
      return Math.abs(meanA - meanB) < 1e-10 ? 1.0 : 0.0;
    }

    double t = Math.abs(meanA - meanB) / pooledStdError;

    // Calculate degrees of freedom (Welch-Satterthwaite equation)
    double numerator = Math.pow(varA / nA + varB / nB, 2);
    double denominator = Math.pow(varA / nA, 2) / (nA - 1) + Math.pow(varB / nB, 2) / (nB - 1);

    // Avoid division by zero
    if (denominator < 1e-10) {
      denominator = 1.0;
    }

    double df = numerator / denominator;

    // Calculate two-tailed p-value
    TDistribution tDist = new TDistribution(df);
    double pValue = 2.0 * (1.0 - tDist.cumulativeProbability(t));

    return pValue;
  }

  /**
   * Determines the severity of a regression based on percentage change and statistical significance.
   *
   * @param percentChange the percentage change (positive means regression/slower)
   * @param pValue the p-value from statistical test
   * @return the severity level
   */
  private RegressionSeverity determineSeverity(double percentChange, double pValue) {
    // Not statistically significant
    if (pValue > SIGNIFICANCE_LEVEL) {
      return RegressionSeverity.NONE;
    }

    // Use absolute value for classification (improvements are also significant)
    double absChange = Math.abs(percentChange);

    if (absChange < MINOR_THRESHOLD) {
      return RegressionSeverity.MINOR;
    } else if (absChange < WARNING_THRESHOLD) {
      return RegressionSeverity.WARNING;
    } else {
      return RegressionSeverity.CRITICAL;
    }
  }

  /**
   * Analyzes multiple benchmark results and returns the worst severity found.
   *
   * @param results array of regression analyses
   * @return the worst (highest) severity found
   */
  public RegressionSeverity getWorstSeverity(RegressionAnalysis[] results) {
    RegressionSeverity worst = RegressionSeverity.NONE;

    for (RegressionAnalysis analysis : results) {
      if (analysis.getSeverity().ordinal() > worst.ordinal()) {
        worst = analysis.getSeverity();
      }
    }

    return worst;
  }
}
