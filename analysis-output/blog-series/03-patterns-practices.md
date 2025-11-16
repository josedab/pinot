# Patterns and Practices in Apache Pinot

**Analysis based on commit: `80062305e3adc0f822123fcc2e52e680be1f336d`**

## Introduction

A codebase's longevity and maintainability depend not just on what it does, but how it's structured. Apache Pinot, with its 5,000+ Java files and 23+ modules, demonstrates mature engineering practices that enable a large distributed team to collaborate effectively. This post explores the design patterns, testing strategies, code quality practices, and error handling approaches that make Pinot's codebase maintainable and extensible.

## Design Patterns

### 1. Service Provider Interface (SPI) Pattern

The SPI pattern is Pinot's primary extensibility mechanism, enabling third-party plugins without modifying core code.

**Structure:**

```
pinot-spi/
├── PinotFS (interface)
├── StreamConsumerFactory (interface)
└── InputFormat (interface)

pinot-plugins/
├── pinot-file-system/
│   ├── S3PinotFS (implementation)
│   ├── HDFSPinotFS (implementation)
│   └── ADLSPinotFS (implementation)
└── pinot-stream-ingestion/
    ├── KafkaStreamConsumerFactory
    └── PulsarStreamConsumerFactory
```

**Interface Example** ([`PinotFS.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-spi/src/main/java/org/apache/pinot/spi/filesystem/PinotFS.java)):

```java
@InterfaceAudience.Public
@InterfaceStability.Stable
public abstract class PinotFS {
  public abstract void init(PinotConfiguration config);

  public abstract boolean mkdir(URI uri) throws IOException;

  public abstract boolean delete(URI segmentUri, boolean forceDelete)
      throws IOException;

  public abstract boolean copy(URI srcUri, URI dstUri) throws IOException;

  public abstract boolean exists(URI fileUri) throws IOException;

  public abstract long length(URI fileUri) throws IOException;

  public abstract String[] listFiles(URI fileUri, boolean recursive)
      throws IOException;

  // ... more methods
}
```

**Plugin Discovery** ([`PluginManager.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-spi/src/main/java/org/apache/pinot/spi/plugin/PluginManager.java)):

```java
// Load plugins via ServiceLoader
ServiceLoader<PinotFS> loader = ServiceLoader.load(PinotFS.class);
for (PinotFS fs : loader) {
  registry.register(fs.getClass().getName(), fs);
}
```

**Plugin Metadata** (`pinot-plugin.properties`):

```properties
name=pinot-s3
pluginClass=org.apache.pinot.plugin.filesystem.S3PinotFS
```

**Benefits:**
- **Open-Closed Principle**: Open for extension, closed for modification
- **Dependency Inversion**: Core depends on abstractions, not implementations
- **Classloader Isolation**: Plugins load in separate classloaders to avoid conflicts

### 2. State Machine Pattern (Helix Integration)

Pinot uses state machines to manage segment lifecycle, ensuring consistent state transitions across distributed components.

**Segment States:**
```
OFFLINE → CONSUMING → ONLINE → DROPPED
    ↓         ↓          ↓
  ERROR ← ← ← ← ← ← ← ←
```

**State Transition Handler** ([`SegmentOnlineOfflineStateModelFactory.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-server/src/main/java/org/apache/pinot/server/starter/helix/SegmentOnlineOfflineStateModelFactory.java)):

```java
public class SegmentOnlineOfflineStateModel extends StateModel {

  @Transition(to = "ONLINE", from = "OFFLINE")
  public void onBecomeOnlineFromOffline(Message message,
                                         NotificationContext context) {
    String tableNameWithType = message.getResourceName();
    String segmentName = message.getPartitionName();

    try {
      _instanceDataManager.addSegment(tableNameWithType, segmentName);
      LOGGER.info("Loaded segment: {} of table: {}",
                  segmentName, tableNameWithType);
    } catch (Exception e) {
      LOGGER.error("Failed to load segment: {}", segmentName, e);
      throw new HelixRollbackException("Failed to load segment");
    }
  }

  @Transition(to = "OFFLINE", from = "ONLINE")
  public void onBecomeOfflineFromOnline(Message message,
                                         NotificationContext context) {
    String segmentName = message.getPartitionName();
    _instanceDataManager.removeSegment(segmentName);
  }

  @Transition(to = "DROPPED", from = "OFFLINE")
  public void onBecomeDroppedFromOffline(Message message,
                                          NotificationContext context) {
    String segmentName = message.getPartitionName();
    _instanceDataManager.deleteSegment(segmentName);
  }
}
```

**Benefits:**
- **Atomic Transitions**: Each state change is well-defined and atomic
- **Error Recovery**: `HelixRollbackException` triggers automatic rollback
- **Distributed Consistency**: Helix ensures all replicas transition consistently

### 3. Factory Pattern

Factories abstract object creation, enabling flexible instantiation based on configuration.

**Example: Index Creator Factory** ([`SegmentColumnarIndexCreator.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-segment-local/src/main/java/org/apache/pinot/segment/local/segment/creator/impl/SegmentColumnarIndexCreator.java)):

```java
private IndexCreator createIndexCreator(ColumnIndexCreationInfo indexCreationInfo,
                                        FieldSpec fieldSpec) {
  IndexType indexType = indexCreationInfo.getIndexType();

  switch (indexType) {
    case INVERTED_INDEX:
      return new InvertedIndexCreator(fieldSpec, indexCreationInfo);
    case RANGE_INDEX:
      return new RangeIndexCreator(fieldSpec, indexCreationInfo);
    case TEXT_INDEX:
      return new LuceneTextIndexCreator(fieldSpec, indexCreationInfo);
    case JSON_INDEX:
      return new JsonIndexCreator(fieldSpec, indexCreationInfo);
    case FST_INDEX:
      return new FSTIndexCreator(fieldSpec, indexCreationInfo);
    default:
      throw new UnsupportedOperationException(
          "Unsupported index type: " + indexType);
  }
}
```

**Benefits:**
- **Centralized Creation Logic**: Single place to instantiate index creators
- **Easy Extension**: Add new index types by extending the switch
- **Type Safety**: Compile-time checking of index types

### 4. Operator Pattern (Volcano Model)

The Volcano iterator model enables composable query execution with lazy evaluation.

**Base Operator** ([`BaseOperator.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-core/src/main/java/org/apache/pinot/core/operator/BaseOperator.java)):

```java
public abstract class BaseOperator<T extends Block> implements Operator<T> {
  protected abstract T getNextBlock();

  public final T nextBlock() {
    if (_executionStatistics != null) {
      _executionStatistics.startTimer();
    }

    T block = getNextBlock();

    if (_executionStatistics != null) {
      _executionStatistics.stopTimer();
    }

    return block;
  }
}
```

**Composable Execution:**

```java
// Build operator tree
FilterOperator filterOp = new FilterOperator(dataSource, predicate);
ProjectionOperator projectionOp = new ProjectionOperator(filterOp, columns);
AggregationOperator aggregationOp = new AggregationOperator(projectionOp, functions);

// Execute via pull-based iteration
while (true) {
  Block block = aggregationOp.nextBlock();
  if (block == null) break;
  // Process block
}
```

**Benefits:**
- **Composability**: Operators can be freely combined
- **Lazy Evaluation**: Data pulled only when needed
- **Memory Efficiency**: Process data in blocks, not all at once
- **Observability**: Built-in execution statistics at each level

### 5. Builder Pattern for Configuration

Complex configuration objects use builders for clarity and validation.

**Example: TableConfig Builder** ([`TableConfig.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-spi/src/main/java/org/apache/pinot/spi/config/table/TableConfig.java)):

```java
TableConfig config = new TableConfig.Builder(TableType.REALTIME)
    .setTableName("userEvents")
    .setSchemaName("userEventsSchema")
    .setTimeColumnName("timestamp")
    .setRetention(new RetentionConfig("7", "DAYS"))
    .setReplication(3)
    .setIndexingConfig(new IndexingConfig.Builder()
        .setInvertedIndexColumns(Arrays.asList("userId", "eventType"))
        .setRangeIndexColumns(Arrays.asList("timestamp"))
        .build())
    .setTenantConfig(new TenantConfig("DefaultTenant", "DefaultTenant"))
    .build();
```

**Benefits:**
- **Fluent API**: Readable configuration code
- **Validation**: Builder validates before creating object
- **Immutability**: Built objects are immutable
- **Defaults**: Builder provides sensible defaults

### 6. Strategy Pattern for Routing

Different routing strategies are selected based on table configuration.

**Routing Strategy Interface:**

```java
public interface RoutingTableProvider {
  Map<String, List<String>> getRoutingTable(BrokerRequest request);
}

// Implementations:
class BalancedRoutingTableProvider implements RoutingTableProvider { }
class ReplicaGroupRoutingTableProvider implements RoutingTableProvider { }
class PartitionAwareRoutingTableProvider implements RoutingTableProvider { }
```

**Selection:**

```java
RoutingTableProvider provider;
if (config.hasReplicaGroupRouting()) {
  provider = new ReplicaGroupRoutingTableProvider(config);
} else if (config.hasPartitionRouting()) {
  provider = new PartitionAwareRoutingTableProvider(config);
} else {
  provider = new BalancedRoutingTableProvider(config);
}
```

**Benefits:**
- **Runtime Selection**: Strategy chosen at runtime based on config
- **Open-Closed**: New strategies added without modifying existing code
- **Testability**: Each strategy tested independently

## Code Organization Strategies

### Module Structure

Pinot organizes code into layers with clear dependencies:

```
┌──────────────────────────────────────┐
│          Applications                 │
│  (controller, broker, server)         │
└──────────────┬───────────────────────┘
               │
┌──────────────▼───────────────────────┐
│          Core Logic                   │
│  (pinot-core, query-planner)          │
└──────────────┬───────────────────────┘
               │
┌──────────────▼───────────────────────┐
│          Storage Layer                │
│  (pinot-segment-local)                │
└──────────────┬───────────────────────┘
               │
┌──────────────▼───────────────────────┐
│          SPI Layer                    │
│  (pinot-spi, pinot-segment-spi)       │
└───────────────────────────────────────┘
```

**Dependency Rules:**
- Applications depend on Core, Storage, and SPI
- Core depends on Storage and SPI
- Storage depends on SPI
- **SPI depends on nothing** (pure interfaces)

### Package Organization

**By Feature, Not Type:**

```
✗ BAD (organized by type):
org.apache.pinot.segment/
├── models/
│   ├── Segment.java
│   └── Index.java
├── services/
│   ├── SegmentService.java
│   └── IndexService.java
└── utils/
    └── SegmentUtils.java

✓ GOOD (organized by feature):
org.apache.pinot.segment/
├── local/
│   ├── segment/
│   │   ├── Segment.java
│   │   └── SegmentManager.java
│   └── indexsegment/
│       ├── IndexSegment.java
│       └── ImmutableSegment.java
└── spi/
    ├── IIndexSegment.java
    └── IndexCreator.java
```

**Benefits:**
- **Feature Cohesion**: Related classes grouped together
- **Easier Navigation**: Find all segment-related code in one place
- **Reduced Coupling**: Features less likely to depend on each other

### API Stability Annotations

Pinot uses Apache Hadoop's stability annotations to communicate API guarantees:

```java
@InterfaceAudience.Public    // Who can use this?
@InterfaceStability.Stable   // How stable is it?
public interface PinotFS { }

@InterfaceAudience.Private   // Internal use only
@InterfaceStability.Unstable // May change anytime
class InternalSegmentUtils { }
```

**Stability Levels:**
- **Stable**: Backward-compatible changes only
- **Evolving**: May change, but with deprecation notices
- **Unstable**: No guarantees, can change anytime

**Audience Levels:**
- **Public**: For external users
- **LimitedPrivate**: For specific consumers
- **Private**: Internal use only

## Testing Approaches

### Test Hierarchy

Pinot employs a three-tier testing strategy:

**1. Unit Tests** (1,320+ test files):
- Test individual classes in isolation
- Fast execution (seconds)
- Mock external dependencies
- Located in `src/test/java` alongside source

**2. Integration Tests** (116 test files):
- Test component interactions
- Embedded cluster (ZooKeeper, Controller, Broker, Server)
- Real Kafka for streaming
- H2 database for query validation
- Slower execution (minutes)

**3. Compatibility Tests**:
- Cross-version compatibility verification
- Side-by-side cluster comparison
- Tests upgrades and downgrades

### Test Base Classes (Template Method Pattern)

Common test scenarios are abstracted into base classes:

**BaseClusterIntegrationTest** ([`BaseClusterIntegrationTest.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-integration-tests/src/test/java/org/apache/pinot/integration/tests/BaseClusterIntegrationTest.java)):

```java
public abstract class BaseClusterIntegrationTest extends ControllerTest {

  @BeforeClass
  public void setUp() throws Exception {
    // Template method with defaults
    startZookeeper();
    startController();
    startBroker();
    startServers(getNumServers());

    // Subclass-specific setup
    setUpTest();
  }

  @AfterClass
  public void tearDown() throws Exception {
    // Cleanup
    stopServers();
    stopBroker();
    stopController();
    stopZookeeper();
  }

  // Hook methods for customization
  protected int getNumServers() { return 1; }
  protected int getNumBrokers() { return 1; }
  protected abstract void setUpTest() throws Exception;
}
```

**Subclass Example:**

```java
public class OfflineClusterIntegrationTest extends BaseClusterIntegrationTest {

  @Override
  protected void setUpTest() throws Exception {
    // Create schema
    addSchema(createSchema());

    // Create table
    addTableConfig(createOfflineTableConfig());

    // Upload segments
    uploadSegments(getSegmentFiles());
  }

  @Test
  public void testCountQuery() {
    String query = "SELECT COUNT(*) FROM myTable";
    JsonNode response = postQuery(query);
    assertEquals(response.get("resultTable").get("rows").get(0).get(0).asLong(),
                 100000L);
  }
}
```

**Benefits:**
- **Reusable Infrastructure**: Cluster setup code shared across tests
- **Consistent Environment**: All tests use same cluster configuration
- **Easy Authoring**: New tests inherit full cluster setup

### H2 Validation Pattern

Every integration test validates Pinot results against H2 (an in-memory SQL database):

```java
@Test
public void testAggregationQuery() throws Exception {
  String query = "SELECT country, COUNT(*), SUM(revenue) " +
                 "FROM sales " +
                 "GROUP BY country " +
                 "ORDER BY COUNT(*) DESC " +
                 "LIMIT 10";

  // Execute on Pinot
  JsonNode pinotResult = postQuery(query);

  // Execute on H2
  Statement h2Statement = _connection.createStatement();
  ResultSet h2Result = h2Statement.executeQuery(query);

  // Compare results
  compareResults(pinotResult, h2Result);
}
```

**Benefits:**
- **Correctness Guarantee**: Query results validated against known-good database
- **Regression Detection**: Changes that break correctness caught immediately
- **Comprehensive Coverage**: 200-10,000 queries per test suite

### Data-Driven Testing with @DataProvider

Parameterized tests using TestNG's `@DataProvider`:

```java
@DataProvider(name = "compressionTypes")
public Object[][] compressionTypes() {
  return new Object[][] {
      {CompressionType.SNAPPY},
      {CompressionType.ZSTANDARD},
      {CompressionType.LZ4},
      {CompressionType.GZIP}
  };
}

@Test(dataProvider = "compressionTypes")
public void testCompressionPerformance(CompressionType compressionType) {
  // Test runs 4 times, once for each compression type
  byte[] data = generateTestData();
  byte[] compressed = compress(data, compressionType);
  byte[] decompressed = decompress(compressed, compressionType);
  assertEquals(data, decompressed);
}
```

**171 tests** use this pattern for comprehensive coverage across variations.

### Benchmark Testing (JMH)

Performance-critical paths have dedicated JMH benchmarks:

**Example: Dictionary Lookup Benchmark** ([`BenchmarkDictionaryLookup.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-perf/src/main/java/org/apache/pinot/perf/BenchmarkDictionaryLookup.java)):

```java
@State(Scope.Benchmark)
@Fork(1)
@Warmup(iterations = 3, time = 10)
@Measurement(iterations = 5, time = 10)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class BenchmarkDictionaryLookup {

  private Dictionary _dictionary;
  private int[] _dictIds;

  @Setup
  public void setUp() {
    _dictionary = createDictionary(1000000);  // 1M entries
    _dictIds = generateRandomIds(10000);
  }

  @Benchmark
  public Object lookupValues() {
    Object[] values = new Object[_dictIds.length];
    for (int i = 0; i < _dictIds.length; i++) {
      values[i] = _dictionary.get(_dictIds[i]);
    }
    return values;
  }
}
```

**69 benchmark classes** cover critical paths like:
- Query execution
- Index creation/lookup
- Compression/decompression
- Data structure operations

## Error Handling and Resilience

### 1. Timeout Enforcement at Multiple Levels

```java
// Query-level timeout
long queryTimeoutMs = _defaultTimeoutMs;
Long timeoutFromOptions = QueryOptionsUtils.getTimeoutMs(options);
if (timeoutFromOptions != null) {
  queryTimeoutMs = timeoutFromOptions;
}

long deadline = System.currentTimeMillis() + queryTimeoutMs;
queryContext.setEndTimeMs(deadline);

// Check during execution
if (System.currentTimeMillis() > queryContext.getEndTimeMs()) {
  throw new TimeoutException("Query timeout: " + queryTimeoutMs + "ms");
}
```

### 2. Resource Exhaustion Protection

**Heap Usage Throttling** ([`ResourceManager.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-core/src/main/java/org/apache/pinot/core/query/scheduler/resources/ResourceManager.java)):

```java
public class ThrottleOnCriticalHeapUsageExecutor extends ExecutorService {
  private static final double CRITICAL_HEAP_USAGE = 0.95;

  @Override
  public void execute(Runnable command) {
    double heapUsage = getHeapUsage();
    if (heapUsage > CRITICAL_HEAP_USAGE) {
      throw new RejectedExecutionException(
          "Heap usage too high: " + heapUsage);
    }
    _delegate.execute(command);
  }
}
```

### 3. Graceful Degradation

**Partial Results on Error:**

```java
try {
  results.add(executeOnSegment(segment, query));
} catch (Exception e) {
  LOGGER.warn("Failed to execute on segment: {}", segment.getName(), e);
  numSegmentsFailed++;

  if (numSegmentsFailed > maxFailedSegments) {
    throw new QueryExecutionException("Too many segment failures");
  }

  // Continue with remaining segments
}
```

### 4. Circuit Breaker Pattern

**Consumer State Machine** ([`RealtimeSegmentDataManager.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-core/src/main/java/org/apache/pinot/core/data/manager/realtime/RealtimeSegmentDataManager.java)):

```java
private static final int MAX_CONSECUTIVE_ERRORS = 5;
private int _consecutiveErrorCount = 0;

private void consumeLoop() {
  while (_state == State.CONSUMING) {
    try {
      MessageBatch batch = _consumer.fetchMessages();
      processBatch(batch);
      _consecutiveErrorCount = 0;  // Reset on success

    } catch (Exception e) {
      _consecutiveErrorCount++;
      LOGGER.error("Error consuming messages: {}", e.getMessage());

      if (_consecutiveErrorCount >= MAX_CONSECUTIVE_ERRORS) {
        _state = State.ERROR;
        LOGGER.error("Too many consecutive errors, entering ERROR state");
        break;
      }

      // Exponential backoff
      Thread.sleep(Math.min(1000 * Math.pow(2, _consecutiveErrorCount), 30000));
    }
  }
}
```

## Code Quality Tools

### 1. Checkstyle

**Configuration:** [`checkstyle.xml`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/config/checkstyle.xml)

**Enforced Rules:**
- 120 character line length
- Proper indentation (2 spaces)
- No wildcard imports
- Required braces for all control structures
- JavaDoc for public APIs
- No empty catch blocks
- Proper annotation placement

**Execution:**
```bash
./mvnw checkstyle:check
```

### 2. Code Formatting (Spotless)

**Automatic code formatting** with Maven Spotless plugin:

```bash
# Check formatting
./mvnw spotless:check

# Fix formatting
./mvnw spotless:apply
```

### 3. License Header Management

All files must have Apache License headers:

```bash
./mvnw license:format
```

### 4. Dependency Version Management

**Centralized in parent POM:**

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>com.google.guava</groupId>
      <artifactId>guava</artifactId>
      <version>${guava.version}</version>
    </dependency>
    <!-- 100+ managed dependencies -->
  </dependencies>
</dependencyManagement>
```

**Benefits:**
- **Version Consistency**: All modules use same dependency versions
- **Security Updates**: Single place to upgrade vulnerable dependencies
- **Conflict Resolution**: Prevents version conflicts

### 5. Binary Compatibility Checking

**SPI modules** use japicmp to ensure backward compatibility:

```xml
<plugin>
  <groupId>com.github.siom79.japicmp</groupId>
  <artifactId>japicmp-maven-plugin</artifactId>
  <configuration>
    <oldVersion>RELEASE</oldVersion>
    <breakBuildOnBinaryIncompatibleModifications>true</breakBuildOnBinaryIncompatibleModifications>
  </configuration>
</plugin>
```

Build fails if public APIs change incompatibly.

## Documentation Practices

### 1. JavaDoc for Public APIs

```java
/**
 * Creates a new segment from the given records.
 *
 * @param tableName Name of the table
 * @param records Records to include in the segment
 * @param config Segment generation configuration
 * @return Generated segment metadata
 * @throws IOException If segment creation fails
 */
@InterfaceAudience.Public
@InterfaceStability.Stable
public SegmentMetadata createSegment(String tableName,
                                     List<GenericRow> records,
                                     SegmentGeneratorConfig config)
    throws IOException {
  // Implementation
}
```

### 2. README Files

**30+ module-specific READMEs** provide:
- Module purpose
- Quick start instructions
- Configuration examples
- Build commands

### 3. Contributing Guidelines

**CONTRIBUTING.md** (233 lines) covers:
- Design document process
- Code formatting standards
- Testing requirements
- License management
- PR submission workflow

## Key Takeaways

1. **SPI Pattern for Extensibility**: Clean interfaces enable plugin ecosystem without core changes.

2. **State Machines for Consistency**: Helix state models ensure atomic, distributed state transitions.

3. **Template Method for Test Reuse**: Base test classes share infrastructure code across hundreds of tests.

4. **H2 Validation for Correctness**: Every integration test validates against reference implementation.

5. **Factory and Builder Patterns**: Flexible object creation with validation and defaults.

6. **Operator Pattern for Composability**: Volcano model enables extensible query execution.

7. **Multi-Level Error Handling**: Timeouts, resource limits, and circuit breakers prevent cascading failures.

8. **Automated Quality Enforcement**: Checkstyle, Spotless, and license checks run on every build.

9. **API Stability Annotations**: Clear communication of backward compatibility guarantees.

10. **Benchmark-Driven Optimization**: JMH benchmarks validate performance improvements.

## What's Next?

In the next post, we'll explore how to extend and integrate Pinot—from writing custom plugins to integrating with Spark, Flink, and other data platforms.

## Further Reading

- [Apache Pinot Plugin Development](https://docs.pinot.apache.org/developers/plugin-architecture)
- [Effective Java (Joshua Bloch)](https://www.pearson.com/us/higher-education/program/Bloch-Effective-Java-3rd-Edition/)
- [Gang of Four Design Patterns](https://en.wikipedia.org/wiki/Design_Patterns)

---

*This analysis is based on Apache Pinot commit `80062305e3adc0f822123fcc2e52e680be1f336d`. Code references link to the specific commit for stability.*
