# RFC-0005: Automated Performance Regression Detection

**Status:** Draft
**Author:** AI Code Analysis System
**Created:** 2025-01-16
**Based on Commit:** `80062305e3adc0f822123fcc2e52e680be1f336d`

## Summary

This RFC proposes integrating Apache Pinot's existing JMH benchmark suite into CI/CD pipelines for automated performance regression detection. The system will track performance metrics over time, detect regressions before merging PRs, and provide historical performance dashboards. This ensures that performance remains a first-class concern throughout development.

## Motivation

### Current State

Pinot has an excellent benchmark suite (`pinot-perf` module with 69 benchmarks) but:
- Benchmarks run manually (not in CI)
- No historical tracking of performance metrics
- Regressions discovered in production
- No automated alerting on performance degradation

### Problem

**Example Regression Scenario:**
1. Developer optimizes code for readability
2. Accidentally introduces performance regression (2x slower)
3. PR merged (code looks good, tests pass)
4. Deployed to production
5. Users report increased latency
6. Root cause analysis takes hours
7. Rollback or hotfix required

**Cost:**
- Production incidents
- Developer time investigating
- User impact (SLA violations)

### Goal

**Shift-left performance testing:**
- Detect regressions before merge
- Track performance trends over time
- Make performance visible in PR reviews

## Detailed Design

### 1. CI Integration Architecture

```
GitHub PR Opened
    ↓
Trigger CI Workflow
    ↓
Run Benchmarks (subset)
    ├─ Core benchmarks (5 min)
    ├─ Compare with baseline (main branch)
    └─ Report results in PR comment
    ↓
Performance Gate
    ├─ Pass: < 10% regression
    ├─ Warning: 10-20% regression (manual review)
    └─ Fail: > 20% regression
    ↓
Merge Decision
```

**Nightly Full Benchmarks:**
```
Scheduled (daily)
    ↓
Run All Benchmarks (69 total, ~60 min)
    ↓
Store Results in Database
    ↓
Generate Performance Report
    ├─ Email to dev list
    ├─ Slack notification if regression
    └─ Update dashboard
```

### 2. Benchmark Selection Strategy

**PR Benchmarks (Fast, ~5 minutes):**
```java
@BenchmarkSuite(suite = "pr-critical")
public class BenchmarkDictionaryLookup { }

@BenchmarkSuite(suite = "pr-critical")
public class BenchmarkQueryEngine { }

@BenchmarkSuite(suite = "pr-critical")
public class BenchmarkFilterOperator { }

// ~10 critical benchmarks total
```

**Nightly Benchmarks (Complete, ~60 minutes):**
- All 69 benchmarks
- Multiple JVM configurations
- Different data sizes
- Garbage collection analysis

### 3. Baseline Management

**Baseline Storage:**

```
benchmarks/
├── baselines/
│   ├── main/
│   │   ├── commit-abc123.json
│   │   ├── commit-def456.json
│   │   └── latest.json -> commit-xyz789.json
│   ├── release-1.0/
│   │   └── baseline.json
│   └── release-1.1/
│       └── baseline.json
└── history/
    └── benchmark-history.db (SQLite)
```

**Baseline Format:**

```json
{
  "commit": "abc123...",
  "timestamp": "2025-01-16T10:00:00Z",
  "jvm": "OpenJDK 11.0.16",
  "benchmarks": [
    {
      "name": "BenchmarkDictionaryLookup.lookupValues",
      "params": {
        "dictionarySize": "1000000",
        "numLookups": "10000"
      },
      "mode": "avgt",
      "score": 25.123,
      "unit": "us/op",
      "error": 1.234
    }
  ]
}
```

### 4. Regression Detection Algorithm

```java
public class RegressionDetector {

  public enum RegressionSeverity {
    NONE,
    MINOR,      // < 10% slower
    WARNING,    // 10-20% slower
    CRITICAL    // > 20% slower
  }

  public RegressionAnalysis analyze(BenchmarkResult current,
                                   BenchmarkResult baseline) {
    double currentScore = current.getScore();
    double baselineScore = baseline.getScore();

    // Calculate percentage change
    double percentChange = ((currentScore - baselineScore) / baselineScore) * 100;

    // Statistical significance test (t-test)
    double pValue = tTest(current, baseline);

    RegressionSeverity severity;
    if (pValue > 0.05) {
      severity = RegressionSeverity.NONE;  // Not statistically significant
    } else if (Math.abs(percentChange) < 10) {
      severity = RegressionSeverity.MINOR;
    } else if (Math.abs(percentChange) < 20) {
      severity = RegressionSeverity.WARNING;
    } else {
      severity = RegressionSeverity.CRITICAL;
    }

    return new RegressionAnalysis(percentChange, pValue, severity);
  }

  private double tTest(BenchmarkResult a, BenchmarkResult b) {
    // Welch's t-test for unequal variances
    double meanA = a.getScore();
    double meanB = b.getScore();
    double varA = a.getError() * a.getError();
    double varB = b.getError() * b.getError();
    int nA = a.getNumMeasurements();
    int nB = b.getNumMeasurements();

    double t = (meanA - meanB) / Math.sqrt(varA / nA + varB / nB);
    double df = Math.pow(varA / nA + varB / nB, 2) /
                (Math.pow(varA / nA, 2) / (nA - 1) +
                 Math.pow(varB / nB, 2) / (nB - 1));

    return tDistribution.cumulativeProbability(df, Math.abs(t));
  }
}
```

### 5. GitHub Actions Workflow

**.github/workflows/benchmarks-pr.yml:**

```yaml
name: Performance Benchmarks (PR)

on:
  pull_request:
    types: [opened, synchronize]
    paths:
      - 'pinot-core/**'
      - 'pinot-segment-local/**'
      - 'pinot-common/**'

jobs:
  benchmark:
    runs-on: ubuntu-latest-8-cores  # Dedicated runner
    timeout-minutes: 15

    steps:
      - uses: actions/checkout@v3

      - name: Setup JDK
        uses: actions/setup-java@v3
        with:
          java-version: '11'

      - name: Restore Maven cache
        uses: actions/cache@v3
        with:
          path: ~/.m2/repository
          key: ${{ runner.os }}-maven-${{ hashFiles('**/pom.xml') }}

      - name: Build project
        run: ./mvnw clean install -DskipTests -Pfast-dev

      - name: Checkout baseline (main branch)
        run: |
          git fetch origin main
          git checkout origin/main
          ./mvnw clean install -DskipTests -Pfast-dev -pl pinot-perf
          mv pinot-perf/target/benchmarks.jar benchmarks-baseline.jar
          git checkout ${{ github.head_ref }}

      - name: Run PR benchmarks
        run: |
          cd pinot-perf/target/pinot-perf-pkg/bin
          ./run-pr-benchmarks.sh > results-current.json

      - name: Run baseline benchmarks
        run: |
          java -jar benchmarks-baseline.jar \
            -rf json -rff results-baseline.json \
            ".*pr-critical.*"

      - name: Analyze results
        id: analyze
        run: |
          python3 scripts/analyze-benchmarks.py \
            --current results-current.json \
            --baseline results-baseline.json \
            --output analysis.md

      - name: Comment PR
        uses: actions/github-script@v6
        with:
          script: |
            const fs = require('fs');
            const analysis = fs.readFileSync('analysis.md', 'utf8');
            github.rest.issues.createComment({
              issue_number: context.issue.number,
              owner: context.repo.owner,
              repo: context.repo.repo,
              body: analysis
            });

      - name: Performance Gate
        run: |
          # Fail if critical regressions detected
          if grep -q "CRITICAL REGRESSION" analysis.md; then
            echo "❌ Critical performance regression detected!"
            exit 1
          fi
```

**.github/workflows/benchmarks-nightly.yml:**

```yaml
name: Performance Benchmarks (Nightly)

on:
  schedule:
    - cron: '0 2 * * *'  # 2 AM UTC daily

jobs:
  full-benchmark:
    runs-on: ubuntu-latest-32-cores
    timeout-minutes: 120

    steps:
      - uses: actions/checkout@v3

      - name: Setup JDK
        uses: actions/setup-java@v3
        with:
          java-version: '11'

      - name: Build project
        run: ./mvnw clean install -DskipTests

      - name: Run all benchmarks
        run: |
          cd pinot-perf/target/pinot-perf-pkg/bin
          ./run-all-benchmarks.sh -rf json -rff results.json

      - name: Store results
        run: |
          python3 scripts/store-benchmark-results.py \
            --results results.json \
            --commit ${{ github.sha }} \
            --database benchmarks.db

      - name: Generate report
        run: |
          python3 scripts/generate-performance-report.py \
            --database benchmarks.db \
            --output report.html

      - name: Publish report
        uses: peaceiris/actions-gh-pages@v3
        with:
          github_token: ${{ secrets.GITHUB_TOKEN }}
          publish_dir: ./report
          destination_dir: benchmarks

      - name: Detect regressions
        run: |
          python3 scripts/detect-regressions.py \
            --database benchmarks.db \
            --threshold 0.10 \
            --output regressions.txt

      - name: Notify on regression
        if: failure()
        uses: slackapi/slack-github-action@v1
        with:
          webhook-url: ${{ secrets.SLACK_WEBHOOK }}
          payload: |
            {
              "text": "⚠️ Performance Regression Detected",
              "blocks": [
                {
                  "type": "section",
                  "text": {
                    "type": "mrkdwn",
                    "text": "Performance regression detected in nightly benchmarks.\n\nCommit: ${{ github.sha }}\n\nSee details: https://apache.github.io/pinot/benchmarks/"
                  }
                }
              ]
            }
```

### 6. Performance Dashboard

**Grafana Dashboard (metrics from benchmarks.db):**

```sql
-- Query for trend chart
SELECT
  DATE(timestamp) as date,
  AVG(score) as avg_score,
  MIN(score) as min_score,
  MAX(score) as max_score
FROM benchmark_results
WHERE name = 'BenchmarkQueryEngine.selectQuery'
  AND timestamp > datetime('now', '-30 days')
GROUP BY DATE(timestamp)
ORDER BY date;
```

**Dashboard Panels:**
1. **Performance Trends:** Line chart of key metrics over time
2. **Regression Alerts:** Table of recent regressions
3. **Benchmark Heatmap:** All benchmarks, color-coded by change
4. **Distribution:** Histogram of current performance
5. **Comparison:** Side-by-side commit comparison

### 7. PR Comment Format

**Example:**

```markdown
## 📊 Performance Benchmark Results

**Commit:** abc1234
**Baseline:** main (xyz7890)

### Summary

- ✅ 8 benchmarks passed
- ⚠️ 2 benchmarks show minor regression
- ❌ 0 critical regressions

### Detailed Results

| Benchmark | Current | Baseline | Change | Status |
|-----------|---------|----------|--------|--------|
| DictionaryLookup.lookup | 25.1 μs/op | 24.8 μs/op | +1.2% | ✅ Pass |
| QueryEngine.selectQuery | 450 μs/op | 420 μs/op | +7.1% | ✅ Pass |
| FilterOperator.scan | 180 μs/op | 160 μs/op | +12.5% | ⚠️ Warning |
| AggregationOperator.sum | 95 μs/op | 88 μs/op | +7.9% | ✅ Pass |

### Warnings

⚠️ **FilterOperator.scan** showed 12.5% regression. This is statistically significant (p=0.02).

**Recommendations:**
- Review changes to `FilterOperator.java`
- Consider profiling with JFR
- If intentional trade-off, document in PR description

### Full Report

[View detailed benchmark results →](https://apache.github.io/pinot/benchmarks/pr-12345)
```

## Configuration

```properties
# Benchmark runner config
pinot.benchmark.pr.enabled=true
pinot.benchmark.pr.suite=pr-critical
pinot.benchmark.pr.timeout.minutes=15
pinot.benchmark.pr.regression.threshold.percent=10

# Nightly config
pinot.benchmark.nightly.enabled=true
pinot.benchmark.nightly.schedule=0 2 * * *
pinot.benchmark.nightly.retention.days=90

# Alerting
pinot.benchmark.alert.slack.webhook=${SLACK_WEBHOOK_URL}
pinot.benchmark.alert.email=dev@pinot.apache.org
```

## Implementation Plan

### Phase 1: Infrastructure Setup (2 weeks)
1. Dedicated GitHub Actions runner
2. Baseline storage (Git LFS + SQLite)
3. Results analysis scripts (Python)

### Phase 2: PR Integration (3 weeks)
1. PR benchmark workflow
2. Regression detection
3. Comment generation
4. Performance gate

### Phase 3: Nightly Benchmarks (2 weeks)
1. Full benchmark workflow
2. Historical tracking
3. Regression detection
4. Alerting

### Phase 4: Dashboard (3 weeks)
1. Performance dashboard (Grafana)
2. Historical trends
3. Comparison tools

### Phase 5: Refinement (2 weeks)
1. Threshold tuning
2. Benchmark selection optimization
3. Documentation

**Total Duration:** ~12 weeks (3 months)

## Success Metrics

- **Detection Rate:** Catch 90%+ of performance regressions before merge
- **False Positive Rate:** < 10%
- **Benchmark Runtime:** PR benchmarks < 10 minutes
- **Developer Adoption:** 80%+ of PRs run benchmarks
- **Time to Detection:** Regressions found in CI, not production

## Backwards Compatibility

- No code changes, only CI/CD infrastructure
- Opt-in for existing PRs
- Required for new PRs (after grace period)

## Alternatives Considered

1. **Continuous Performance Testing Platform (e.g., Bencher)**
   - Pros: Purpose-built solution
   - Cons: External dependency, cost
   - Decision: Evaluate as alternative if DIY insufficient

2. **Full Benchmark on Every PR**
   - Pros: Complete coverage
   - Cons: 60 min CI time unacceptable
   - Decision: Subset for PR, full nightly

---
