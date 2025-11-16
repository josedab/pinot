# Developer Getting Started Guide

Welcome to Apache Pinot development! This guide will help you set up your development environment and make your first contribution.

## Quick Start (Recommended)

The fastest way to get started is using Docker:

```bash
# Clone and setup
git clone https://github.com/apache/pinot.git
cd pinot

# One-command setup
./scripts/dev-setup.sh

# Environment ready! 🎉
# Controller UI: http://localhost:9000
# Query Console: http://localhost:9000/query
```

See [Docker Development Setup](#docker-development) for details.

## Prerequisites

### Required
- **Java**: JDK 11 or later (tested with JDK 11, 17, 21)
- **Maven**: 3.6.0 or later
- **Git**: 2.x

### Optional (for full development)
- **Docker**: For local cluster testing
- **Node.js**: 14+ (for UI development)
- **Python**: 3.7+ (for integration tests)

### Verify Prerequisites

```bash
# Check Java
java -version
# Should show: openjdk version "11.0.x" or later

# Check Maven
mvn --version
# Should show: Apache Maven 3.6.x or later

# Check Git
git --version
```

## Initial Setup

### 1. Clone Repository

```bash
git clone https://github.com/apache/pinot.git
cd pinot
```

### 2. Build Project

**First build (15-30 minutes):**
```bash
# Full build with all tests
mvn clean install

# OR faster build (skip tests)
mvn clean install -DskipTests

# OR fastest build (fast-dev profile)
mvn clean install -DskipTests -Pfast-dev
```

**Understanding profiles:**
- Default: Full build with all modules and tests
- `-DskipTests`: Skip test execution (faster)
- `-Pfast-dev`: Skip code quality checks (fastest)

### 3. Verify Build

```bash
# Should show "BUILD SUCCESS"
# Binaries in: pinot-distribution/target/apache-pinot-*-bin/
```

## Project Structure

```
pinot/
├── pinot-common/              # Shared utilities and constants
├── pinot-core/                # Core query execution engine
├── pinot-segment-*/           # Segment format and indexing
│   ├── pinot-segment-local/   # Local segment operations
│   └── pinot-segment-spi/     # Segment interfaces
├── pinot-query-*/             # Query processing
│   ├── pinot-query-planner/   # Query planning
│   └── pinot-query-runtime/   # Query execution
├── pinot-controller/          # Cluster controller
├── pinot-broker/              # Query broker
├── pinot-server/              # Data server
├── pinot-minion/              # Background tasks
├── pinot-plugins/             # Plugin modules
│   ├── pinot-input-format/    # Data format plugins
│   ├── pinot-stream-ingestion/# Stream consumer plugins
│   └── pinot-metrics/         # Metrics plugins
├── pinot-integration-tests/   # End-to-end tests
└── pinot-distribution/        # Release packaging
```

## Development Workflows

### Running Tests

**Fast tests only (< 2 minutes):**
```bash
mvn test -Pfast-tests
```

**Specific module:**
```bash
cd pinot-core
mvn test
```

**Specific test class:**
```bash
mvn test -Dtest=SegmentPrunerTest
```

**Specific test method:**
```bash
mvn test -Dtest=SegmentPrunerTest#testTimeRangePruning
```

**Integration tests:**
```bash
mvn verify -Pintegration-tests
```

### Running Pinot Locally

**Option 1: Quick Start Script (Recommended)**
```bash
# Starts controller, broker, server in Docker
./scripts/dev-setup.sh

# Access UI at http://localhost:9000
```

**Option 2: Manual Start (for debugging)**

```bash
# Build distribution
mvn clean install -DskipTests -Pfast-dev

# Navigate to distribution
cd pinot-distribution/target/apache-pinot-*-bin

# Start ZooKeeper (terminal 1)
bin/pinot-admin.sh StartZookeeper

# Start Controller (terminal 2)
bin/pinot-admin.sh StartController

# Start Broker (terminal 3)
bin/pinot-admin.sh StartBroker

# Start Server (terminal 4)
bin/pinot-admin.sh StartServer
```

### Creating a Test Table

```bash
# Add sample table
bin/pinot-admin.sh AddTable \
  -tableConfigFile examples/batch/airlineStats/airlineStats_offline_table_config.json \
  -schemaFile examples/batch/airlineStats/airlineStats_schema.json

# Load sample data
bin/pinot-admin.sh LaunchDataIngestionJob \
  -jobSpecFile examples/batch/airlineStats/ingestionJobSpec.yaml
```

## Docker Development

### Using docker-compose

```bash
# Start full cluster
docker-compose up -d

# View logs
docker-compose logs -f pinot-controller

# Stop cluster
docker-compose down

# Rebuild and restart
docker-compose up -d --build
```

### Building Docker Image

```bash
# Build Pinot
mvn clean install -DskipTests -Pfast-dev

# Build Docker image
docker build -f docker/Dockerfile.dev -t pinot:dev .

# Run container
docker run -p 9000:9000 pinot:dev StartController
```

## IDE Setup

### IntelliJ IDEA (Recommended)

1. **Import Project:**
   - File → Open → Select `pom.xml`
   - Import as Maven project

2. **Configure JDK:**
   - File → Project Structure → Project
   - Set SDK to JDK 11+

3. **Enable Annotation Processing:**
   - Settings → Build → Compiler → Annotation Processors
   - Check "Enable annotation processing"

4. **Code Style:**
   - Settings → Editor → Code Style
   - Import: `config/codestyle/pinot-intellij-style.xml`

5. **Run Configurations:**
   ```
   Main class: org.apache.pinot.controller.ControllerStarter
   VM options: -Xmx4G
   Program arguments: (none)
   ```

### Eclipse

1. **Import Project:**
   - File → Import → Maven → Existing Maven Projects
   - Select pinot directory

2. **Set JDK:**
   - Project → Properties → Java Build Path
   - Set JRE System Library to JDK 11+

3. **Code Formatter:**
   - Window → Preferences → Java → Code Style → Formatter
   - Import: `config/codestyle/pinot-eclipse-style.xml`

### VS Code

1. **Install Extensions:**
   - Java Extension Pack
   - Maven for Java

2. **Open Folder:**
   - File → Open Folder → Select pinot directory

3. **Maven Integration:**
   - Extensions will auto-detect pom.xml

## Making Changes

### 1. Create Feature Branch

```bash
git checkout -b my-feature-branch
```

### 2. Make Changes

```bash
# Edit code
vim pinot-core/src/main/java/...

# Build and test
mvn clean install -DskipTests
mvn test -Dtest=MyNewTest
```

### 3. Code Quality

**Run code style checks:**
```bash
mvn checkstyle:check
```

**Run static analysis:**
```bash
mvn spotbugs:check
```

**Fix formatting:**
```bash
mvn spotless:apply
```

### 4. Commit Changes

```bash
git add .
git commit -m "Add feature: description"
```

See [CONTRIBUTING.md](../../CONTRIBUTING.md) for commit message guidelines.

### 5. Create Pull Request

```bash
# Push branch
git push origin my-feature-branch

# Create PR on GitHub
# https://github.com/apache/pinot/compare
```

## Common Development Tasks

### Adding a New Index Type

1. Implement `IndexCreator` interface
2. Implement `IndexReader` interface
3. Add configuration to `IndexConfig`
4. Add tests in `pinot-segment-local`
5. Update documentation

### Adding a New Stream Consumer

1. Create plugin module in `pinot-plugins/pinot-stream-ingestion/`
2. Implement `StreamConsumerFactory`
3. Implement `PartitionGroupConsumer`
4. Add dependencies to plugin pom.xml
5. Test with integration tests

### Adding a New Aggregation Function

1. Implement `AggregationFunction` interface
2. Register in `AggregationFunctionFactory`
3. Add tests in `pinot-core`
4. Update SQL reference documentation

## Debugging Tips

### Enable Debug Logging

**Controller:**
```properties
# conf/pinot-controller-log4j2.xml
<Logger name="org.apache.pinot.controller" level="debug"/>
```

**Query Tracing:**
```sql
-- Add trace to query
SELECT /*+ trace */ * FROM myTable WHERE ...
```

### Attach Debugger

**IntelliJ:**
1. Run → Debug
2. Set breakpoints in code
3. Step through execution

**Remote Debugging:**
```bash
# Start with debug port
JAVA_OPTS="-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=5005" \
  bin/pinot-admin.sh StartController

# Attach IntelliJ debugger to localhost:5005
```

### Useful Commands

```bash
# Check ZooKeeper state
bin/pinot-admin.sh ZkExplorer -zkAddress localhost:2181 -cmd get -path /PinotCluster

# Validate segment
bin/pinot-admin.sh VerifySegment -segmentDir /path/to/segment

# Test query
bin/pinot-admin.sh PostQuery \
  -brokerHost localhost \
  -brokerPort 8099 \
  -query "SELECT COUNT(*) FROM myTable"
```

## Getting Help

- **Slack**: [apache-pinot.slack.com](https://apache-pinot.slack.com)
  - #dev channel for development questions
  - #troubleshooting for issues

- **Mailing List**: dev@pinot.apache.org
  - Subscribe: dev-subscribe@pinot.apache.org

- **GitHub Issues**: [github.com/apache/pinot/issues](https://github.com/apache/pinot/issues)

- **Documentation**: [docs.pinot.apache.org](https://docs.pinot.apache.org)

## Next Steps

- Read [Architecture Documentation](../architecture/README.md)
- Review [Contribution Guidelines](../../CONTRIBUTING.md)
- Check [Good First Issues](https://github.com/apache/pinot/labels/good%20first%20issue)
- Join the [Community](https://pinot.apache.org/community)

Happy coding! 🚀
