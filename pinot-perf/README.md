<!--

    Licensed to the Apache Software Foundation (ASF) under one
    or more contributor license agreements.  See the NOTICE file
    distributed with this work for additional information
    regarding copyright ownership.  The ASF licenses this file
    to you under the Apache License, Version 2.0 (the
    "License"); you may not use this file except in compliance
    with the License.  You may obtain a copy of the License at

      http://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing,
    software distributed under the License is distributed on an
    "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
    KIND, either express or implied.  See the License for the
    specific language governing permissions and limitations
    under the License.

-->

Pinot Perf Package
===
Pinot perf package contains a set of performance benchmark for Pinot components with integrated performance regression detection.

Note: this package will pull `org.openjdk.jmh:jmh-core`, which is based on `GPL 2 license`.

## Table of Contents

- [Quick Start](#quick-start)
- [Running Benchmarks](#running-benchmarks)
- [Performance Regression Detection](#performance-regression-detection)
- [CI/CD Integration](#cicd-integration)
- [Configuration](#configuration)
- [Contributing](#contributing)

## Quick Start

### Building Benchmarks

1. Build the source
```bash
cd <root_source_code>/pinot-perf
../mvnw package -DskipTests
```

2. The above command will generate `target/pinot-perf-pkg` and `target/benchmarks.jar`

### Running Individual Benchmarks

Run benchmark using generated scripts:
```bash
cd target/pinot-perf-pkg/bin
./pinot-BenchmarkDictionary.sh
```

### Running All Benchmarks

Using JMH directly:
```bash
cd pinot-perf
java -jar target/benchmarks.jar
```

## Running Benchmarks

### Running PR Critical Benchmarks

For quick feedback during development, run the critical benchmark subset:

```bash
cd pinot-perf
./scripts/run-pr-benchmarks.sh
```

This runs a curated set of benchmarks (~5-10 minutes) focusing on:
- Dictionary operations
- Query engine performance
- Filter operations
- Aggregation operations

### Running All Benchmarks (Nightly)

For comprehensive performance testing:

```bash
cd pinot-perf
./scripts/run-all-benchmarks.sh
```

This runs all benchmarks with more iterations for higher accuracy (~60+ minutes).

### Customizing Benchmark Execution

You can customize benchmark execution with environment variables:

```bash
# Custom warmup and measurement iterations
WARMUP_ITERATIONS=5 MEASUREMENT_ITERATIONS=10 ./scripts/run-pr-benchmarks.sh

# Custom output file
./scripts/run-all-benchmarks.sh my-results.json
```

## Performance Regression Detection

This package includes an automated performance regression detection system that:
- Detects performance regressions before merging PRs
- Tracks performance trends over time
- Provides statistical analysis of performance changes
- Generates performance reports and alerts

### How It Works

1. **PR Benchmarks**: When you open a PR, a subset of critical benchmarks runs automatically
2. **Baseline Comparison**: Results are compared against the main branch baseline
3. **Statistical Analysis**: Welch's t-test determines if changes are statistically significant
4. **Severity Classification**:
   - **Improvement**: Performance got better
   - **Minor**: < 10% regression (acceptable)
   - **Warning**: 10-20% regression (requires review)
   - **Critical**: > 20% regression (may block merge)
5. **PR Comment**: Results are posted as a PR comment with recommendations

### Analyzing Benchmark Results

To manually analyze benchmark results:

```bash
python3 scripts/analyze-benchmarks.py \
  --current results-current.json \
  --baseline results-baseline.json \
  --output analysis.md
```

This generates a markdown report with:
- Summary statistics
- Detailed comparison table
- Regression warnings
- Performance improvement highlights

### Storing Results in Database

For historical tracking:

```bash
python3 scripts/store-benchmark-results.py \
  --results results.json \
  --commit $(git rev-parse HEAD) \
  --database benchmarks.db
```

### Detecting Regressions

To detect regressions from historical data:

```bash
python3 scripts/detect-regressions.py \
  --database benchmarks.db \
  --threshold 0.10 \
  --output regressions.txt
```

### Generating Performance Reports

To generate an HTML performance dashboard:

```bash
python3 scripts/generate-performance-report.py \
  --database benchmarks.db \
  --output report.html
```

## CI/CD Integration

### GitHub Actions Workflows

Two workflows are provided:

#### 1. PR Benchmarks (`.github/workflows/benchmarks-pr.yml`)

Automatically runs on PRs touching performance-critical code:
- Runs critical benchmark subset
- Compares against main branch baseline
- Posts results as PR comment
- Warns on significant regressions

#### 2. Nightly Benchmarks (`.github/workflows/benchmarks-nightly.yml`)

Runs daily to track performance trends:
- Executes all benchmarks
- Stores results in database
- Generates performance report
- Creates issues on regression
- Publishes dashboard to GitHub Pages

### Viewing Results

- **PR Comments**: Results appear automatically on PRs
- **Performance Dashboard**: Available at `https://<org>.github.io/<repo>/benchmarks/`
- **Workflow Artifacts**: Download detailed results from GitHub Actions

## Configuration

Configuration is managed through `benchmark.properties`:

### Key Settings

```properties
# Regression thresholds
pinot.benchmark.pr.regression.threshold.percent=10
pinot.benchmark.pr.regression.critical.threshold.percent=20

# Benchmark execution
pinot.benchmark.pr.warmup.iterations=2
pinot.benchmark.pr.measurement.iterations=3

# Alert settings
pinot.benchmark.alert.slack.webhook=${SLACK_WEBHOOK_URL}
pinot.benchmark.alert.email=dev@pinot.apache.org
```

See `benchmark.properties` for all available configuration options.

## Contributing

### Adding New Benchmarks

1. Create a new JMH benchmark class in `src/main/java/org/apache/pinot/perf/`
2. Annotate with `@BenchmarkSuite` to specify which suites it belongs to:

```java
@BenchmarkSuite(suite = "pr-critical", description = "Tests dictionary lookup performance")
@State(Scope.Benchmark)
public class MyBenchmark {
    @Benchmark
    public void testMethod() {
        // Benchmark code
    }
}
```

3. Add to `pom.xml` if it needs a standalone runner script

### Benchmark Best Practices

- Use `@BenchmarkSuite(suite = "pr-critical")` for benchmarks that should run in PRs
- Keep PR benchmarks fast (< 1 second per iteration)
- Use appropriate warmup iterations to ensure JIT compilation
- Avoid I/O operations in benchmarks when possible
- Use JMH annotations correctly: `@State`, `@Setup`, `@TearDown`
- Measure operations/second (`Mode.Throughput`) or time/operation (`Mode.AverageTime`)

### Testing Your Changes

Before submitting a PR:

1. Run PR benchmarks locally:
   ```bash
   ./scripts/run-pr-benchmarks.sh
   ```

2. Check for regressions:
   ```bash
   python3 scripts/analyze-benchmarks.py \
     --current results-pr.json \
     --baseline baseline.json \
     --output analysis.md
   ```

3. Review the analysis report for any unexpected changes

## Architecture

### Components

- **Regression Detection** (`org.apache.pinot.perf.regression`):
  - `RegressionDetector`: Statistical analysis using Welch's t-test
  - `BenchmarkResult`: Data model for benchmark results
  - `RegressionAnalysis`: Analysis result with severity classification
  - `BenchmarkBaseline`: Baseline management

- **Analysis Scripts** (`scripts/`):
  - `analyze-benchmarks.py`: Compares results and generates reports
  - `store-benchmark-results.py`: Stores results in SQLite database
  - `detect-regressions.py`: Detects regressions from historical data
  - `generate-performance-report.py`: Creates HTML dashboard

- **Workflows** (`.github/workflows/`):
  - `benchmarks-pr.yml`: PR validation workflow
  - `benchmarks-nightly.yml`: Nightly tracking workflow

## Troubleshooting

### Benchmarks Failing to Run

**Issue**: `benchmarks.jar` not found

**Solution**:
```bash
cd pinot-perf
../mvnw clean package -DskipTests
```

### Python Script Errors

**Issue**: Missing dependencies

**Solution**:
```bash
pip3 install --upgrade pip
# Scripts use only standard library, no external dependencies needed
```

### Database Errors

**Issue**: Database locked or corrupted

**Solution**:
```bash
rm benchmarks.db
# Database will be recreated on next run
```

## References

- [JMH Documentation](https://github.com/openjdk/jmh)
- [RFC-0005: Automated Performance Regression Detection](../analysis-output/rfcs/RFC-0005-automated-performance-regression-detection.md)
- [Apache Pinot Documentation](https://docs.pinot.apache.org/)
