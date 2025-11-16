# Deep Dive: Query Processing in Apache Pinot

**Analysis based on commit: `80062305e3adc0f822123fcc2e52e680be1f336d`**

## Introduction

Apache Pinot's ability to deliver sub-second query responses across petabyte-scale datasets stems from its sophisticated query processing pipeline. This post takes you through the journey of a SQL query—from the moment it hits a broker to the final result returned to the client. We'll explore the dual query engines (V1 and V2), the operator tree execution model, and the critical optimizations that enable Pinot's impressive performance.

## The Query Journey: End-to-End Flow

```
┌─────────────┐
│   Client    │
│  (SQL Query)│
└──────┬──────┘
       │
       ▼
┌─────────────────────────────────────────┐
│           Broker                        │
│  1. Parse SQL (Apache Calcite)         │
│  2. Optimize & Rewrite                  │
│  3. Route (find servers/segments)       │
│  4. Scatter (send to servers)           │
└───────────┬─────────────────────────────┘
            │ (parallel)
     ┌──────┼──────┐
     ▼      ▼      ▼
┌─────────────────────┐
│   Servers           │
│  5. Build Operators │
│  6. Execute Query   │
│  7. Return Partial  │
└──────┬──────────────┘
       │
       ▼
┌─────────────────────┐
│      Broker         │
│  8. Gather Results  │
│  9. Reduce/Aggregate│
│ 10. Return Final    │
└─────────────────────┘
```

## Phase 1: SQL Parsing and Compilation

### Apache Calcite Integration

Pinot leverages **Apache Calcite**, a powerful SQL parser and optimizer, for query processing.

**Parser Configuration** ([`CalciteSqlParser.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-common/src/main/java/org/apache/pinot/sql/parsers/CalciteSqlParser.java)):

```java
SqlParser.Config PARSER_CONFIG = SqlParser.config()
    .withLex(Lex.MYSQL_ANSI)
    .withConformance(SqlConformanceEnum.BABEL)
    .withIdentifierMaxLength(1024);
```

Key features:
- **MySQL ANSI compatibility**: Familiar syntax for MySQL users
- **Babel conformance**: Relaxed SQL standard for flexibility
- **1024-character identifiers**: Support for long table/column names

### Parsing Steps

1. **Lexical Analysis**: SQL string → tokens
2. **Syntax Analysis**: Tokens → Abstract Syntax Tree (AST)
3. **Semantic Analysis**: AST → validated logical plan
4. **PinotQuery Generation**: Calcite AST → Pinot's internal representation

**Example Query:**
```sql
SELECT userId, COUNT(*) as event_count, SUM(value) as total_value
FROM userEvents
WHERE timestamp >= 1640000000000
  AND eventType IN ('click', 'view')
GROUP BY userId
ORDER BY event_count DESC
LIMIT 100
```

This becomes a `PinotQuery` object containing:
- **DataSource**: Table(s) to query
- **SelectList**: Columns and aggregations
- **FilterExpression**: WHERE clause predicates
- **GroupByList**: GROUP BY columns
- **OrderByList**: Sorting specifications
- **Limit**: Result size restriction

## Phase 2: Query Optimization and Rewriting

Before execution, Pinot applies multiple query rewriters to optimize performance and enforce policies.

### Query Rewriters Chain

**Broker-Side Rewriters** ([`QueryRewriterFactory.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-broker/src/main/java/org/apache/pinot/broker/requesthandler/QueryRewriterFactory.java)):

1. **AliasApplier**: Resolves column aliases
2. **PredicateComparisonRewriter**: Optimizes comparison operations
3. **OrToInClauseFilterRewriter**: Converts `col=1 OR col=2` → `col IN (1,2)`
4. **ExpressionMinMaxRewriter**: Pushes min/max into expressions
5. **CompileTimeFunctionsInvoker**: Evaluates compile-time constants
6. **FilterSimplifier**: Simplifies boolean logic
7. **RlsFiltersRewriter**: Injects row-level security filters
8. **NonAggregationGroupByToDistinctQueryRewriter**: Optimizes DISTINCT queries

### Row-Level Security (RLS) Example

RLS filters are automatically injected based on user identity:

**Configuration:**
```properties
pinot.broker.access.control.principals.alice.mytable.rls=country='US'
```

**Original Query:**
```sql
SELECT * FROM mytable WHERE age > 18
```

**Rewritten Query:**
```sql
SELECT * FROM mytable WHERE age > 18 AND country='US'
```

This happens transparently via [`RlsFiltersRewriter.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-broker/src/main/java/org/apache/pinot/broker/requesthandler/rewriter/RlsFiltersRewriter.java).

### Subquery Optimization

**IN_PARTITIONED_SUBQUERY** to **IN_ID_SET** conversion ([`ServerQueryExecutorV1Impl.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-core/src/main/java/org/apache/pinot/core/query/executor/ServerQueryExecutorV1Impl.java#L485-L521)):

```java
// Convert IN (SELECT id FROM other_table WHERE ...)
// To: IN (precomputed_id_set)
if (filterExpression.getType() == ExpressionType.FUNCTION
    && function.getOperator().equals("IN_PARTITIONED_SUBQUERY")) {
  // Execute subquery once
  Set<String> idSet = executeSubquery(subquery);
  // Replace with IN_ID_SET for efficient execution
  return createInIdSetFilter(idSet);
}
```

This optimization reduces N subquery executions to 1.

## Phase 3: Query Routing

The broker determines which servers and segments to query based on the cluster's current state.

### Routing Strategy

**Key Components:**
- **RoutingManager**: Maintains routing tables per query type
- **RoutingTable**: Maps segments → servers
- **Instance Selector**: Chooses replica when multiple exist

**Routing Types:**

1. **Balanced Routing**: Distribute load evenly across servers
2. **Replica-Group Routing**: Route all segments from same replica group
3. **Partition-Pruning Routing**: Skip partitions based on predicates
4. **Strict Replica-Group**: Enforce same replica group for all segments

### Segment Pruning

Before routing, segments are pruned based on metadata:

**Time-Based Pruning** (for hybrid tables):
```java
// Query: WHERE timestamp BETWEEN 1640000000 AND 1641000000
// Segment metadata: minTime=1639000000, maxTime=1639999999
// Decision: SKIP (no overlap)
```

**Partition-Based Pruning**:
```java
// Query: WHERE userId = 12345
// Table partitioned on userId with hash function
// Partition: hash(12345) % 10 = 5
// Decision: Only query segments from partition 5
```

**Bloom Filter Pruning**:
```java
// Query: WHERE email = 'alice@example.com'
// Segment has bloom filter on email
// Bloom filter check: MISS
// Decision: SKIP segment
```

## Phase 4: Distributed Execution

Once routing determines the target segments, the broker scatters queries to servers.

### Single-Stage (V1) Query Engine

**Architecture:** Scatter-gather with broker-side reduction

**Server-Side Execution** ([`ServerQueryExecutorV1Impl.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-core/src/main/java/org/apache/pinot/core/query/executor/ServerQueryExecutorV1Impl.java)):

```java
public synchronized void start() {
  _queryExecutorService = new QueryExecutorService(
      _instanceDataManager, _resourceManager);

  _queryExecutorService.start();

  // Thread pools for query execution
  // - Query runners: num_cores (for result serialization)
  // - Query workers: 2 * num_cores (for query processing)
}
```

**Query Execution Steps on Server:**

1. **Acquire Resources**: Check thread pool capacity
2. **Build Operator Tree**: Construct execution plan
3. **Execute Per Segment**: Parallel execution across segments
4. **Combine Results**: Merge segment-level results
5. **Serialize Response**: Convert to wire format
6. **Return to Broker**: Send partial aggregates

### Multi-Stage (V2) Query Engine

**Architecture:** Distributed pipeline with intermediate stages

**Key Difference:** Multiple execution stages with data shuffling between servers.

**Example: Distributed Join**

```sql
SELECT u.name, COUNT(e.eventId)
FROM users u
JOIN events e ON u.userId = e.userId
WHERE e.timestamp > 1640000000
GROUP BY u.name
```

**Execution Plan:**
```
Stage 3 (Broker): Final aggregation
    ↑
Stage 2 (Server): GROUP BY aggregation
    ↑
Stage 1 (Server): Hash join
    ↑
Stage 0 (Server): Table scans (users, events)
```

**Mailbox System**: Stages communicate via gRPC-based mailboxes for data exchange.

**Implementation** ([`OpChainSchedulerService.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-query-runtime/src/main/java/org/apache/pinot/query/runtime/executor/OpChainSchedulerService.java)):

```java
// 1024 fine-grained locks for concurrent query execution
private static final int NUM_QUERY_LOCKS = 1 << 10;
private static final int QUERY_LOCK_MASK = NUM_QUERY_LOCKS - 1;

private ReadWriteLock getQueryLock(long requestId) {
  return _queryLocks[(int) (requestId & QUERY_LOCK_MASK)];
}
```

## Phase 5: Operator Tree Execution

Pinot uses the **Volcano iterator model** for query execution—a classic operator pattern where each operator implements `getNextBlock()`.

### Operator Hierarchy

```
BaseOperator
├── FilterOperator (produces matching doc IDs)
├── ProjectionOperator (reads column values)
├── TransformOperator (evaluates expressions)
├── AggregationOperator (computes aggregates)
├── GroupByOperator (grouped aggregation)
├── OrderByOperator (sorting)
└── CombineOperator (merges segment results)
```

**Location:** [`/pinot-core/src/main/java/org/apache/pinot/core/operator/`](https://github.com/apache/pinot/tree/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-core/src/main/java/org/apache/pinot/core/operator)

### Example: Aggregation Query Execution

**Query:**
```sql
SELECT COUNT(*), SUM(value), MAX(price)
FROM sales
WHERE country = 'US' AND timestamp > 1640000000
```

**Operator Tree:**
```
CombineOperator
    ↓
AggregationOperator (COUNT, SUM, MAX)
    ↓
TransformOperator (evaluate predicates)
    ↓
FilterOperator (country='US' AND timestamp>...)
    ↓
DataSource (segment)
```

**Execution Flow:**

1. **FilterOperator.getNextBlock()**:
   - Check inverted index for `country='US'`
   - Check range index for `timestamp>1640000000`
   - Intersect bitmaps → matching document IDs
   - Return: `[0, 5, 7, 12, 15, ...]` (doc IDs)

2. **TransformOperator.getNextBlock()**:
   - Receive doc IDs from filter
   - Read column values for matching docs
   - Return: data blocks with values

3. **AggregationOperator.getNextBlock()**:
   - Iterate through data blocks
   - Accumulate: `count++`, `sum += value`, `max = max(max, price)`
   - Return: partial aggregates `{count: 1000, sum: 55000, max: 299.99}`

4. **CombineOperator.getNextBlock()**:
   - Merge results from all segments
   - Return: final aggregates `{count: 50000, sum: 2750000, max: 999.99}`

### Filter Optimization: Index Selection

Pinot intelligently selects the best index for filtering ([`FilterOperator.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-core/src/main/java/org/apache/pinot/core/operator/filter/FilterOperator.java)):

**Index Priority:**
1. **Sorted Index**: O(log n) for sorted columns
2. **Inverted Index**: O(1) bitmap lookup
3. **Range Index**: O(log n) for range queries
4. **Bloom Filter**: O(1) probabilistic check (for NOT IN)
5. **Scan**: O(n) last resort

**Example Decision Tree:**
```
Query: WHERE userId = 12345
├─ Has sorted index on userId? → Use sorted index lookup
├─ Has inverted index on userId? → Use bitmap lookup
└─ Otherwise → Full column scan with predicate evaluation
```

### Data Block Caching

To avoid redundant data fetching, Pinot employs block-level caching ([`DataBlockCache.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-core/src/main/java/org/apache/pinot/core/common/DataBlockCache.java)):

```java
public int[] getDictIdsForSVColumn(String column) {
  int[] dictIds = (int[]) _dictIdsMap.get(column);

  if (_columnDictIdLoaded.add(column)) {  // Lazy loading
    if (dictIds == null) {
      dictIds = new int[_length];
      _dictIdsMap.put(column, dictIds);
    }
    _dataFetcher.fetchDictIds(column, _docIds, _length, dictIds);
  }

  return dictIds;  // Reuse for subsequent access
}
```

**Benefits:**
- Multiple operators accessing same column reuse data
- Lazy loading reduces memory footprint
- Buffer reuse across blocks

## Phase 6: Result Aggregation (Broker)

After servers return partial results, the broker performs final aggregation.

### Single-Stage Reduction

**Aggregation Functions:**
- **Additive**: SUM, COUNT → simple addition
- **Min/Max**: MIN, MAX → comparison
- **Complex**: AVG → weighted average (sum/count)
- **Distinct**: DISTINCTCOUNT → HyperLogLog merge

**Example: SUM Reduction**
```
Server 1: {sum: 1000}
Server 2: {sum: 2000}
Server 3: {sum: 1500}
→ Broker: {sum: 4500}
```

**Example: AVG Reduction**
```
Server 1: {sum: 1000, count: 100}
Server 2: {sum: 2000, count: 200}
Server 3: {sum: 1500, count: 150}
→ Broker: {sum: 4500, count: 450, avg: 10.0}
```

### Group By Result Merging

For GROUP BY queries, broker merges top-K results from each server:

**Server 1:**
```
userId=1, count=100
userId=2, count=90
userId=3, count=80
```

**Server 2:**
```
userId=2, count=110
userId=4, count=95
userId=1, count=85
```

**Broker Merge (TOP 2):**
```
userId=2, count=200  (90+110)
userId=1, count=185  (100+85)
```

**Implementation:** Priority queue-based merge for efficient top-K selection.

## Query Timeout and Resource Management

Pinot enforces strict resource limits to prevent runaway queries.

### Timeout Enforcement

**Three Timeout Levels:**

1. **Query-Level Timeout** (from query options):
```sql
SELECT /*+ queryOptions='timeoutMs=5000' */ * FROM table
```

2. **Table-Level Timeout** (from table config)

3. **Instance-Level Default** (server configuration)

**Implementation** ([`ServerQueryExecutorV1Impl.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-core/src/main/java/org/apache/pinot/core/query/executor/ServerQueryExecutorV1Impl.java)):

```java
long queryTimeoutMs = _defaultTimeoutMs;
Long timeoutFromQueryOptions =
    QueryOptionsUtils.getTimeoutMs(queryContext.getQueryOptions());

if (timeoutFromQueryOptions != null) {
  queryTimeoutMs = timeoutFromQueryOptions;
}

long queryEndTimeMs = System.currentTimeMillis() + queryTimeoutMs;
queryContext.setEndTimeMs(queryEndTimeMs);

// Operators check deadline during execution
if (System.currentTimeMillis() > queryContext.getEndTimeMs()) {
  throw new TimeoutException("Query exceeded timeout");
}
```

### Resource Management

**Thread Pool Configuration** ([`ResourceManager.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-core/src/main/java/org/apache/pinot/core/query/scheduler/resources/ResourceManager.java)):

```java
int numCores = Runtime.getRuntime().availableProcessors();
DEFAULT_QUERY_RUNNER_THREADS = numCores;          // Priority 7
DEFAULT_QUERY_WORKER_THREADS = 2 * numCores;      // Normal priority

// Heap usage throttling
protected ExecutorService wrapExecutorService(ExecutorService executor) {
  return new ThrottleOnCriticalHeapUsageExecutor(executor);
}
```

**Throttling:** When heap usage exceeds 95%, query admission is blocked to prevent OOM.

## Performance Optimizations

### 1. Segment-Level Parallelism

Queries execute in parallel across segments within a server:

```java
// Process segments in parallel using worker thread pool
List<Future<SegmentResult>> futures = new ArrayList<>();
for (IndexSegment segment : segments) {
  futures.add(executorService.submit(() -> executeOnSegment(segment, query)));
}

// Combine results
for (Future<SegmentResult> future : futures) {
  combineResults(future.get());
}
```

### 2. Early Termination

For LIMIT queries, execution stops once enough results are collected:

```java
// Selection query with LIMIT 100
if (collectedRows >= limit) {
  break;  // Stop processing remaining segments
}
```

### 3. Predicate Pushdown

Filters are pushed to the lowest level (segment scan) to reduce data movement:

```sql
-- Original
SELECT * FROM (SELECT * FROM sales) WHERE country='US'

-- Optimized (filter pushed down)
SELECT * FROM sales WHERE country='US'
```

### 4. Dictionary Encoding

String columns use dictionary IDs for efficient comparisons:

```java
// Instead of comparing strings
"United States".equals(value)  // Expensive

// Compare integer IDs
dictionaryId == 42  // Fast
```

### 5. Vectorized Execution (Experimental)

Batch processing of values for CPU efficiency:

```java
// Scalar: process one value at a time
for (int i = 0; i < numDocs; i++) {
  result[i] = value[i] * 2;
}

// Vectorized: process in batches (SIMD-friendly)
for (int i = 0; i < numDocs; i += 4) {
  // Process 4 values together
}
```

## Query Metrics and Observability

Pinot provides comprehensive query metrics ([`ServerMetrics.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-common/src/main/java/org/apache/pinot/common/metrics/ServerMetrics.java)):

**Query Phase Timers:**
- `SCHEDULER_WAIT_MS`: Time waiting in queue
- `QUERY_PROCESSING_MS`: Total processing time
- `BUILD_QUERY_PLAN_MS`: Operator tree construction
- `QUERY_PLAN_EXECUTION_MS`: Actual execution
- `QUERY_RESPONSE_SERIALIZATION_MS`: Response encoding

**Query Counters:**
- `QUERIES`: Total query count
- `QUERY_TIMEOUT_EXCEPTIONS`: Timeout count
- `QUERY_EXECUTION_EXCEPTIONS`: Error count

**Per-Query Statistics:**
```json
{
  "timeUsedMs": 45,
  "numDocsScanned": 1000000,
  "numEntriesScannedInFilter": 500000,
  "numEntriesScannedPostFilter": 10000,
  "numSegmentsQueried": 12,
  "numSegmentsProcessed": 12,
  "numSegmentsMatched": 8,
  "totalDocs": 5000000
}
```

## Key Takeaways

1. **Dual Query Engines**: V1 for simple aggregations, V2 for complex joins and multi-stage operations.

2. **Apache Calcite Powers Parsing**: Industry-standard SQL parser enables robust query processing.

3. **Operator Tree Model**: Volcano-style iterators provide composable, extensible query execution.

4. **Intelligent Index Selection**: Automatic selection of best index (sorted, inverted, range, bloom) based on query patterns.

5. **Aggressive Caching**: Block-level caching prevents redundant data fetching.

6. **Timeout Enforcement**: Multi-level timeouts prevent resource exhaustion.

7. **Segment Pruning**: Metadata-based pruning skips irrelevant segments before execution.

8. **Parallel Execution**: Segment-level parallelism within servers, server-level parallelism across cluster.

## What's Next?

In the next post, we'll explore the design patterns and engineering practices that make Pinot's codebase maintainable and extensible—from the SPI plugin architecture to testing strategies and code quality tools.

## Further Reading

- [Pinot Query Syntax](https://docs.pinot.apache.org/users/user-guide-query/querying-pinot)
- [Apache Calcite Documentation](https://calcite.apache.org)
- [Volcano Iterator Model](https://dl.acm.org/doi/10.1145/93597.98720)

---

*This analysis is based on Apache Pinot commit `80062305e3adc0f822123fcc2e52e680be1f336d`. Code references link to the specific commit for stability.*
