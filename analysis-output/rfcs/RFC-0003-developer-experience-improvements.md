# RFC-0003: Developer Experience Improvements

**Status:** Draft
**Author:** AI Code Analysis System
**Created:** 2025-01-16
**Based on Commit:** `80062305e3adc0f822123fcc2e52e680be1f336d`

## Summary

This RFC proposes improvements to Apache Pinot's developer experience, addressing pain points that slow down contributions and onboarding. The proposal includes in-repository architecture documentation, enhanced test infrastructure, improved error messages, Docker-based local development environment, and better documentation discoverability. These changes will reduce the time-to-first-contribution and improve overall maintainability.

## Motivation

### Current Pain Points

1. **No In-Repo Architecture Documentation**
   - Heavy reliance on external docs at docs.pinot.apache.org
   - No architecture diagrams in repository
   - New contributors struggle to understand system design

2. **Long Build Times**
   - Initial build takes 15-30 minutes
   - Even fast-dev profile is slow
   - No incremental build optimization

3. **Complex Local Setup**
   - Requires Java, Node.js, protobuf, macOS-specific tooling
   - No one-command environment setup
   - Integration tests require manual cluster setup

4. **Scattered Documentation**
   - README, CONTRIBUTING.md, external docs, Confluence wiki
   - No single source of truth
   - Configuration examples hard to find

5. **Limited Test Tooling**
   - No test categorization (@Fast, @Slow, @Integration)
   - No automated flaky test detection
   - Integration tests take 20+ minutes

### Impact on Contributors

- **First Contribution**: 2-4 hours for environment setup
- **Understanding Architecture**: 1-2 days of code reading
- **Running Tests**: 30+ minutes for full suite
- **Finding Examples**: Scattered across multiple locations

## Detailed Design

### 1. In-Repository Architecture Documentation

**Create `.docs/architecture/` directory:**

```
.docs/
├── architecture/
│   ├── README.md (C4 Context diagram)
│   ├── containers.md (C4 Container diagram)
│   ├── components.md (C4 Component diagram - per module)
│   ├── query-flow.md (Query execution flow)
│   ├── ingestion-flow.md (Real-time ingestion flow)
│   ├── decisions/
│   │   ├── 0001-helix-for-coordination.md
│   │   ├── 0002-off-heap-memory.md
│   │   ├── 0003-columnar-storage.md
│   │   └── template.md
│   └── diagrams/
│       ├── architecture-overview.mmd (Mermaid)
│       ├── query-execution.mmd
│       └── segment-lifecycle.mmd
├── developer/
│   ├── getting-started.md
│   ├── build-guide.md
│   ├── testing-guide.md
│   ├── debugging-guide.md
│   └── common-issues.md
└── examples/
    ├── table-configs/
    ├── queries/
    └── ingestion-specs/
```

**Example Architecture Decision Record:**

```markdown
# ADR-0002: Off-Heap Memory for Segments

**Status:** Accepted
**Date:** 2018-05-15
**Deciders:** Engineering Team

## Context

Segment data can be GB-TB in size. On-heap storage causes:
- Unpredictable GC pauses (minutes)
- OutOfMemoryErrors under load
- Difficulty tuning heap size

## Decision

Use memory-mapped files (MMAP) and DirectByteBuffers for segment storage.

## Consequences

**Positive:**
- Predictable latency (no GC pauses)
- OS manages paging efficiently
- Larger datasets than available heap

**Negative:**
- Manual memory management complexity
- Platform-specific behavior
- Potential SEGFAULT risks

## Implementation

- PinotDataBuffer abstraction
- MMAP for immutable segments
- DirectByteBuffer for mutable segments
```

**Mermaid Diagrams:**

```mermaid
%% architecture-overview.mmd
graph TB
    Client[Client Application]
    Broker[Broker<br/>Query Router]
    Server[Server<br/>Data & Execution]
    Controller[Controller<br/>Metadata Manager]
    Minion[Minion<br/>Background Tasks]
    ZK[ZooKeeper]
    Kafka[Kafka/Streaming]

    Client -->|SQL Query| Broker
    Broker -->|Scatter| Server
    Server -->|Partial Results| Broker
    Broker -->|Final Result| Client

    Controller -->|Manage| ZK
    Broker -->|State| ZK
    Server -->|State| ZK

    Server -->|Consume| Kafka
    Minion -->|Tasks| Server
    Controller -->|Schedule| Minion
```

### 2. Enhanced Test Infrastructure

**Test Categorization:**

```java
// New test categories
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface FastTest {
  // Tests completing in < 100ms
}

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface IntegrationTest {
  // Tests requiring cluster
}

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface FlakyTest {
  String reason();
  String jiraTicket();
}

// Usage
@Test
@FastTest
public void testDictionaryLookup() {
  // Fast unit test
}

@Test
@IntegrationTest
public void testClusterQuery() {
  // Full cluster test
}

@Test
@FlakyTest(reason = "Timing dependent", jiraTicket = "PINOT-1234")
public void testRealtimeConsumption() {
  // Known flaky test
}
```

**Maven Test Profiles:**

```xml
<!-- Run only fast tests (for quick feedback) -->
<profile>
  <id>fast-tests</id>
  <build>
    <plugins>
      <plugin>
        <artifactId>maven-surefire-plugin</artifactId>
        <configuration>
          <groups>org.apache.pinot.test.FastTest</groups>
          <excludedGroups>org.apache.pinot.test.FlakyTest</excludedGroups>
        </configuration>
      </plugin>
    </plugins>
  </build>
</profile>

<!-- Run integration tests -->
<profile>
  <id>integration-tests</id>
  <build>
    <plugins>
      <plugin>
        <artifactId>maven-failsafe-plugin</artifactId>
        <configuration>
          <groups>org.apache.pinot.test.IntegrationTest</groups>
        </configuration>
      </plugin>
    </plugins>
  </build>
</profile>
```

**Flaky Test Retry:**

```java
public class FlakyTestRetryAnalyzer implements IRetryAnalyzer {
  private static final int MAX_RETRY = 3;
  private int _retryCount = 0;

  @Override
  public boolean retry(ITestResult result) {
    Method method = result.getMethod().getConstructorOrMethod().getMethod();
    FlakyTest annotation = method.getAnnotation(FlakyTest.class);

    if (annotation != null && _retryCount < MAX_RETRY) {
      _retryCount++;
      LOGGER.warn("Retrying flaky test: {} (attempt {}/{}). Reason: {}",
          method.getName(), _retryCount, MAX_RETRY, annotation.reason());
      return true;
    }

    return false;
  }
}
```

### 3. Docker-Based Development Environment

**docker-compose.yml:**

```yaml
version: '3.8'

services:
  zookeeper:
    image: zookeeper:3.9
    ports:
      - "2181:2181"

  kafka:
    image: confluentinc/cp-kafka:7.5.0
    depends_on:
      - zookeeper
    ports:
      - "9092:9092"
    environment:
      KAFKA_ZOOKEEPER_CONNECT: zookeeper:2181
      KAFKA_ADVERTISED_LISTENERS: PLAINTEXT://localhost:9092

  pinot-controller:
    build:
      context: .
      dockerfile: docker/Dockerfile.dev
    command: StartController
    depends_on:
      - zookeeper
    ports:
      - "9000:9000"
    volumes:
      - ./build:/pinot/build
      - ./config:/pinot/config

  pinot-broker:
    build:
      context: .
      dockerfile: docker/Dockerfile.dev
    command: StartBroker
    depends_on:
      - pinot-controller
    ports:
      - "8099:8099"

  pinot-server:
    build:
      context: .
      dockerfile: docker/Dockerfile.dev
    command: StartServer
    depends_on:
      - pinot-controller
    ports:
      - "8098:8098"
    volumes:
      - ./data:/pinot/data
```

**Quick Start Script:**

```bash
#!/bin/bash
# scripts/dev-setup.sh

set -e

echo "🚀 Setting up Apache Pinot development environment..."

# Check prerequisites
command -v docker >/dev/null 2>&1 || {
  echo "❌ Docker is required but not installed."
  exit 1
}

# Build project
echo "📦 Building Pinot..."
./mvnw clean install -DskipTests -Pfast-dev

# Start services
echo "🐳 Starting Docker services..."
docker-compose up -d

# Wait for services
echo "⏳ Waiting for services to be ready..."
./scripts/wait-for-pinot.sh

echo "✅ Development environment ready!"
echo ""
echo "📊 Controller UI: http://localhost:9000"
echo "🔍 Query Console: http://localhost:9000/query"
echo "📖 Documentation: http://localhost:9000/help"
echo ""
echo "Run tests: ./mvnw test -Pfast-tests"
echo "Stop services: docker-compose down"
```

### 4. Improved Error Messages

**Current:**
```
Exception in thread "main" java.lang.RuntimeException: Failed to load segment
    at org.apache.pinot.segment.local.SegmentLoader.load(SegmentLoader.java:123)
```

**Improved:**
```
❌ Failed to load segment: segment_OFFLINE_myTable_0_20250116

Possible causes:
  1. Segment file corrupted (checksum mismatch)
  2. Incompatible segment version (expected v3, found v2)
  3. Missing index files (inverted index configured but file missing)

Troubleshooting:
  - Verify segment integrity: bin/pinot-admin.sh VerifySegment -segmentDir <path>
  - Check version compatibility: docs.pinot.apache.org/operators/operating-pinot/segment-versions
  - Review server logs: tail -f logs/pinot-server.log

For more help: https://apache-pinot.slack.com/archives/troubleshooting

Original error: IOException: File not found: segment_OFFLINE_myTable_0_20250116/userId.inv
```

**Error Message Builder:**

```java
public class EnhancedErrorMessages {

  public static String formatSegmentLoadError(Throwable cause, String segmentName) {
    StringBuilder sb = new StringBuilder();
    sb.append("❌ Failed to load segment: ").append(segmentName).append("\n\n");

    sb.append("Possible causes:\n");
    if (cause instanceof IOException) {
      sb.append("  1. Segment file corrupted or missing\n");
      sb.append("  2. Insufficient disk space\n");
      sb.append("  3. File permissions issue\n");
    } else if (cause instanceof VersionMismatchException) {
      sb.append("  1. Incompatible segment version\n");
      sb.append("  2. Pinot version upgrade required\n");
    }

    sb.append("\nTroubleshooting:\n");
    sb.append("  - Verify segment: bin/pinot-admin.sh VerifySegment -segmentDir <path>\n");
    sb.append("  - Check logs: tail -f logs/pinot-server.log\n");

    sb.append("\nFor more help: https://apache-pinot.slack.com/archives/troubleshooting\n");
    sb.append("\nOriginal error: ").append(cause.getMessage());

    return sb.toString();
  }
}
```

### 5. Documentation Consolidation

**Single docs/ Directory:**

```
docs/
├── README.md (master index)
├── getting-started/
│   ├── quickstart.md
│   ├── concepts.md
│   └── installation.md
├── developers/
│   ├── setup.md
│   ├── building.md
│   ├── testing.md
│   ├── contributing.md
│   └── architecture/ (C4 diagrams)
├── operators/
│   ├── deployment.md
│   ├── configuration.md
│   ├── monitoring.md
│   └── troubleshooting.md
├── users/
│   ├── querying.md
│   ├── table-config.md
│   ├── indexing.md
│   └── best-practices.md
└── reference/
    ├── api.md
    ├── sql-reference.md
    ├── config-reference.md
    └── metrics.md
```

**Documentation Search:**

```bash
# scripts/doc-search.sh
#!/bin/bash
# Search all documentation

grep -r "$1" docs/ \
  --include="*.md" \
  --line-number \
  --color=always \
  | less -R
```

## Implementation Plan

### Phase 1: Architecture Documentation (2 weeks)
1. Create `.docs/architecture/` structure
2. Write ADRs for key decisions
3. Create Mermaid diagrams
4. Link from main README

### Phase 2: Test Infrastructure (3 weeks)
1. Define test category annotations
2. Add Maven profiles
3. Implement retry analyzer
4. Categorize existing tests
5. Update CI workflows

### Phase 3: Docker Development Environment (2 weeks)
1. Create docker-compose.yml
2. Build dev Dockerfile
3. Write setup scripts
4. Test on Linux/macOS/Windows
5. Documentation

### Phase 4: Error Messages (2 weeks)
1. Identify top 20 error scenarios
2. Implement enhanced error messages
3. Add troubleshooting links
4. Update exception handling

### Phase 5: Documentation Consolidation (3 weeks)
1. Create docs/ structure
2. Migrate content from various sources
3. Build documentation site (Docusaurus/mkdocs)
4. Add search functionality
5. Update links throughout codebase

**Total Duration:** ~12 weeks (3 months)

## Backwards Compatibility

- All changes are additive
- Existing workflows continue to work
- Documentation improvements don't break builds

## Alternatives Considered

1. **GitHub Codespaces:** Cloud-based dev environment
   - Pros: Zero local setup
   - Cons: Requires GitHub, costs money
   - Decision: Offer as optional alternative

2. **Bazel Build System:** Replace Maven
   - Pros: Faster incremental builds
   - Cons: Massive migration effort, community unfamiliar
   - Decision: Not worth disruption

3. **External Documentation Site:** Keep docs outside repo
   - Pros: Better rendering, versioning
   - Cons: Harder to keep in sync
   - Decision: Maintain both (docs/ + external site)

## Success Metrics

- Time-to-first-contribution: 2-4 hours → 30 minutes
- Fast test suite: < 2 minutes (vs 30+ minutes full suite)
- Architecture question PRs: Reduce by 50%
- Docker setup success rate: 95%+
- Documentation findability: < 30 seconds to find common topics

---
