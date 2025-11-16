# Performance Regression Detection System

This document describes the automated performance regression detection system for Apache Pinot, implemented according to [RFC-0005](analysis-output/rfcs/RFC-0005-automated-performance-regression-detection.md).

## Overview

The performance regression detection system automatically detects performance regressions in PRs and tracks performance trends over time. This "shifts left" performance testing, catching issues before they reach production.

## Quick Start

### For Contributors

When you open a PR that touches performance-critical code, benchmarks run automatically:

1. Open your PR
2. Wait for the "Performance Benchmarks (PR)" workflow to complete (~10-15 minutes)
3. Review the benchmark results posted as a PR comment
4. If there are warnings or regressions, investigate and address them

### For Maintainers

The nightly benchmark workflow runs daily at 2 AM UTC:

1. All benchmarks execute with comprehensive settings
2. Results are stored in the benchmark database
3. Performance dashboard is updated
4. If regressions are detected, an issue is created automatically

## Architecture

```
┌─────────────────────────────────────────────────────────────────┐
│                        Pull Request                             │
└────────────────────────┬────────────────────────────────────────┘
                         │
                         ▼
┌─────────────────────────────────────────────────────────────────┐
│              GitHub Actions: PR Workflow                        │
│  ┌──────────────────────────────────────────────────────────┐  │
│  │ 1. Build PR branch + main branch                         │  │
│  │ 2. Run critical benchmarks on both                       │  │
│  │ 3. Compare results using statistical analysis            │  │
│  │ 4. Post comment to PR with results                       │  │
│  └──────────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────────┘
                         │
                         ▼
┌─────────────────────────────────────────────────────────────────┐
│                    PR Comment                                   │
│  📊 Performance Benchmark Results                               │
│                                                                 │
│  ✅ 8 benchmarks passed                                         │
│  ⚠️  2 benchmarks show warning                                  │
│  ❌ 0 critical regressions                                      │
└─────────────────────────────────────────────────────────────────┘

┌─────────────────────────────────────────────────────────────────┐
│                  Nightly (Scheduled)                            │
└────────────────────────┬────────────────────────────────────────┘
                         │
                         ▼
┌─────────────────────────────────────────────────────────────────┐
│            GitHub Actions: Nightly Workflow                     │
│  ┌──────────────────────────────────────────────────────────┐  │
│  │ 1. Run ALL benchmarks (comprehensive)                    │  │
│  │ 2. Store results in SQLite database                      │  │
│  │ 3. Detect regressions vs historical baseline             │  │
│  │ 4. Generate HTML performance dashboard                   │  │
│  │ 5. Publish to GitHub Pages                               │  │
│  │ 6. Create issue if regression detected                   │  │
│  └──────────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────────┘
                         │
                         ▼
┌─────────────────────────────────────────────────────────────────┐
│              Performance Dashboard                              │
│  https://apache.github.io/pinot/benchmarks/                     │
│                                                                 │
│  - Historical trends                                            │
│  - Benchmark comparisons                                        │
│  - Regression alerts                                            │
└─────────────────────────────────────────────────────────────────┘
```

## Components

### 1. Core Java Components (`pinot-perf/src/main/java/org/apache/pinot/perf/regression`)

- **`RegressionDetector`**: Performs statistical analysis using Welch's t-test to determine if performance changes are significant
- **`BenchmarkResult`**: Data model for storing benchmark results
- **`RegressionAnalysis`**: Analysis result with severity classification
- **`RegressionSeverity`**: Enum for severity levels (NONE, MINOR, WARNING, CRITICAL)
- **`BenchmarkBaseline`**: Manages baseline benchmark results
- **`BenchmarkSuite`**: Annotation for categorizing benchmarks

### 2. Analysis Scripts (`scripts/`)

- **`analyze-benchmarks.py`**: Compares current results against baseline and generates markdown report
- **`store-benchmark-results.py`**: Stores results in SQLite database for historical tracking
- **`detect-regressions.py`**: Detects regressions from historical data
- **`generate-performance-report.py`**: Generates HTML performance dashboard

### 3. Benchmark Runners (`pinot-perf/scripts/`)

- **`run-pr-benchmarks.sh`**: Runs critical benchmark subset for PR validation
- **`run-all-benchmarks.sh`**: Runs all benchmarks for comprehensive analysis

### 4. GitHub Actions Workflows (`.github/workflows/`)

- **`benchmarks-pr.yml`**: Runs on PRs to detect regressions
- **`benchmarks-nightly.yml`**: Runs daily for comprehensive tracking

## How Regression Detection Works

### Statistical Analysis

The system uses **Welch's t-test** to determine if performance differences are statistically significant:

1. **Compare Means**: Current score vs baseline score
2. **Calculate Variance**: Account for measurement error
3. **Compute t-statistic**: Measure the difference
4. **Determine p-value**: Probability that difference is due to chance
5. **Apply Threshold**: p < 0.05 means statistically significant

### Severity Classification

| Severity | Percentage Change | Action |
|----------|------------------|---------|
| **Improvement** | Negative (faster) | 🚀 Celebrate! |
| **None** | < 10% or not significant | ✅ Pass |
| **Minor** | < 10% and significant | ✅ Pass (acceptable) |
| **Warning** | 10-20% | ⚠️  Manual review required |
| **Critical** | > 20% | ❌ May block merge |

### Example Analysis

```java
RegressionDetector detector = new RegressionDetector();

BenchmarkResult current = new BenchmarkResult(
    "QueryEngine.select",
    params,
    "avgt",
    450.0,  // current: 450 μs
    "us/op",
    15.0,   // error: ±15 μs
    10      // measurements
);

BenchmarkResult baseline = new BenchmarkResult(
    "QueryEngine.select",
    params,
    "avgt",
    420.0,  // baseline: 420 μs
    "us/op",
    12.0,   // error: ±12 μs
    10
);

RegressionAnalysis analysis = detector.analyze(current, baseline);

// Result:
// - percentChange: +7.1%
// - pValue: 0.03 (statistically significant)
// - severity: MINOR (acceptable)
```

## Configuration

Edit `pinot-perf/benchmark.properties` to customize:

```properties
# Regression thresholds
pinot.benchmark.pr.regression.threshold.percent=10
pinot.benchmark.pr.regression.critical.threshold.percent=20

# Benchmark execution
pinot.benchmark.pr.warmup.iterations=2
pinot.benchmark.pr.measurement.iterations=3

# Alert settings
pinot.benchmark.alert.email=dev@pinot.apache.org
```

## Running Benchmarks Locally

### Quick Validation (PR Benchmarks)

```bash
cd pinot-perf

# Build
../mvnw clean package -DskipTests

# Run critical benchmarks
./scripts/run-pr-benchmarks.sh

# Analyze results (if you have baseline)
python3 ../scripts/analyze-benchmarks.py \
  --current results-pr.json \
  --baseline baseline.json \
  --output analysis.md
```

### Comprehensive Analysis (All Benchmarks)

```bash
cd pinot-perf

# Run all benchmarks
./scripts/run-all-benchmarks.sh

# Store in database
python3 ../scripts/store-benchmark-results.py \
  --results results-all.json \
  --commit $(git rev-parse HEAD) \
  --database ../benchmarks.db

# Generate report
python3 ../scripts/generate-performance-report.py \
  --database ../benchmarks.db \
  --output ../report.html
```

## Adding New Benchmarks

### 1. Create Benchmark Class

```java
package org.apache.pinot.perf;

import org.apache.pinot.perf.regression.BenchmarkSuite;
import org.openjdk.jmh.annotations.*;
import java.util.concurrent.TimeUnit;

@BenchmarkSuite(suite = "pr-critical", description = "Tests MyComponent performance")
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class BenchmarkMyComponent {

    @Setup
    public void setUp() {
        // Initialize test data
    }

    @Benchmark
    public void testOperation() {
        // Code to benchmark
    }
}
```

### 2. Build and Test

```bash
cd pinot-perf
../mvnw clean package -DskipTests
java -jar target/benchmarks.jar BenchmarkMyComponent
```

### 3. Verify It Runs in PR Suite

```bash
./scripts/run-pr-benchmarks.sh
```

## Best Practices

### For Benchmark Authors

1. **Use `@BenchmarkSuite` annotation** to categorize benchmarks
2. **Keep PR benchmarks fast**: < 1 second per iteration
3. **Use sufficient iterations**: 2-3 warmup, 3-5 measurement for PR benchmarks
4. **Avoid I/O operations**: Benchmarks should be CPU-bound when possible
5. **Use JMH correctly**: Read JMH documentation on avoiding common pitfalls

### For Developers

1. **Run benchmarks before submitting PR** if you changed performance-critical code
2. **Review benchmark results** in PR comments
3. **Investigate regressions**: Don't ignore warnings
4. **Document intentional trade-offs**: If regression is acceptable, explain why in PR

### For Reviewers

1. **Check benchmark results** on PRs touching performance-critical code
2. **Question regressions**: Even "minor" ones may compound
3. **Request justification**: For any regression > 5%
4. **Celebrate improvements**: Recognize performance wins

## Troubleshooting

### Benchmarks Not Running on PR

**Check**:
- Does PR touch files in `pinot-core`, `pinot-segment-local`, `pinot-common`, or `pinot-perf`?
- Is GitHub Actions enabled for the repository?
- Check workflow logs for errors

### High Variance in Results

**Causes**:
- System load during benchmark
- Insufficient warmup iterations
- JIT compilation not stabilized

**Solutions**:
- Run locally on dedicated hardware
- Increase warmup iterations
- Use more forks (`-f 3`)

### False Positives

**Causes**:
- Natural variance in measurements
- Threshold too sensitive

**Solutions**:
- Increase measurement iterations
- Adjust `pinot.benchmark.regression.significance.level`
- Re-run benchmarks

## Metrics and Success Criteria

Track these metrics to measure system effectiveness:

- **Detection Rate**: % of regressions caught before merge (target: > 90%)
- **False Positive Rate**: % of warnings that aren't real regressions (target: < 10%)
- **Time to Detection**: How quickly regressions are found (target: < 30 min)
- **PR Benchmark Runtime**: Time for PR benchmarks to complete (target: < 15 min)

## Future Enhancements

Potential improvements for future iterations:

1. **Machine Learning**: Use ML to predict regressions based on code changes
2. **Adaptive Thresholds**: Adjust thresholds based on benchmark variance
3. **Flamegraph Integration**: Automatically generate flamegraphs for regressions
4. **Cross-JVM Testing**: Test across different JVM versions
5. **Hardware Profiles**: Compare results across different hardware configurations

## References

- **RFC**: [RFC-0005: Automated Performance Regression Detection](analysis-output/rfcs/RFC-0005-automated-performance-regression-detection.md)
- **JMH Documentation**: https://github.com/openjdk/jmh
- **Statistical Testing**: https://en.wikipedia.org/wiki/Welch%27s_t-test
- **Pinot Perf README**: [pinot-perf/README.md](pinot-perf/README.md)

## Support

For questions or issues:

1. Check the [Troubleshooting](#troubleshooting) section
2. Review [pinot-perf/README.md](pinot-perf/README.md)
3. Open an issue on GitHub
4. Ask on the dev mailing list: dev@pinot.apache.org
