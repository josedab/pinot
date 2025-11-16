# Query Execution Flow

This document describes the end-to-end query execution flow in Apache Pinot.

## High-Level Flow

```mermaid
sequenceDiagram
    participant Client
    participant Broker
    participant Server1
    participant Server2
    participant ZooKeeper

    Client->>Broker: SQL Query
    Broker->>Broker: Parse & Optimize
    Broker->>ZooKeeper: Get Routing Table
    ZooKeeper-->>Broker: Server Assignments

    par Scatter Query
        Broker->>Server1: Execute Query
        Broker->>Server2: Execute Query
    end

    par Process Segments
        Server1->>Server1: Execute on Segments
        Server2->>Server2: Execute on Segments
    end

    par Return Results
        Server1-->>Broker: Partial Results
        Server2-->>Broker: Partial Results
    end

    Broker->>Broker: Merge & Aggregate
    Broker-->>Client: Final Result
```

## Detailed Steps

### 1. Query Submission (Client → Broker)

**Client Side:**
- Application sends HTTP POST to `/query/sql` endpoint
- Query can be in SQL or PQL format
- Optional request parameters: timeout, trace, debugOptions

**Broker Side:**
- `BrokerRequestHandler` receives query
- Authentication and authorization checks
- Query is added to request queue

### 2. Query Parsing (Broker)

**SQL Parsing:**
```java
// Implemented in: pinot-core/src/main/java/org/apache/pinot/core/query/compiler/
SqlCompiler compiler = new SqlCompiler();
BrokerRequest brokerRequest = compiler.compileToBrokerRequest(query);
```

**Steps:**
1. Parse SQL using Calcite parser
2. Validate table and column names
3. Generate BrokerRequest protobuf
4. Apply query rewrite rules
5. Optimize aggregations and filters

**Key Classes:**
- `CalciteSqlParser` - SQL parsing
- `RequestCompiler` - Query compilation
- `QueryOptimizer` - Query optimization

### 3. Routing Table Lookup (Broker → ZooKeeper)

**External View:**
```java
// Get routing table from Helix
RoutingTable routingTable = _routingManager.getRoutingTable(tableName);
Map<ServerInstance, List<String>> serverToSegments =
    routingTable.getServerToSegmentsMap();
```

**Routing Strategies:**
- **BalancedInstanceSelector**: Even distribution across servers
- **ReplicaGroupInstanceSelector**: Sticky routing to replica groups
- **StrictReplicaGroupInstanceSelector**: Single replica group per query

**Considerations:**
- Segment pruning based on time range
- Server health and availability
- Load balancing across replicas

### 4. Query Scattering (Broker → Servers)

**Scatter Phase:**
```java
// Send query to each server
Map<ServerRoutingInstance, Future<ServerQueryResponse>> futures =
    _queryRouter.submitQuery(requestId, brokerRequest, serverToSegments, timeout);
```

**Each server receives:**
- BrokerRequest protobuf
- List of segments to query
- Request ID for tracking
- Timeout deadline

**Communication:**
- Protocol: gRPC or Netty (configurable)
- Compression: Optional (gzip, lz4)
- Connection pooling for efficiency

### 5. Query Execution (Server)

**Server-Side Processing:**

```mermaid
graph TB
    A[Receive Query] --> B[Plan Generation]
    B --> C[Segment Selection]
    C --> D[Parallel Execution]
    D --> E[Segment Operator 1]
    D --> F[Segment Operator 2]
    D --> G[Segment Operator N]
    E --> H[Combine Results]
    F --> H
    G --> H
    H --> I[Return to Broker]
```

**Execution Steps:**

1. **Plan Generation** (`InstancePlanMakerImplV2`)
   - Create execution plan for each segment
   - Identify operators: Filter, Project, Aggregate, etc.
   - Optimize operator order

2. **Segment Loading**
   - Load segments from disk (MMAP) or off-heap memory
   - Access indexes: inverted, sorted, range, star-tree
   - Apply bloom filters and metadata pruning

3. **Parallel Execution** (`QueryExecutor`)
   - Execute query on each segment in parallel
   - Thread pool: configurable worker threads
   - Each segment is processed independently

4. **Operator Execution**
   - **FilterOperator**: Apply predicates using indexes
   - **ProjectionOperator**: Select required columns
   - **AggregationOperator**: Compute aggregations
   - **GroupByOperator**: Group and aggregate
   - **OrderByOperator**: Sort results

5. **Result Combination**
   - Combine results from all segments
   - Apply LIMIT and ORDER BY
   - Format response as DataTable

### 6. Result Gathering (Server → Broker)

**Server Response:**
```protobuf
message ServerQueryResponse {
  DataTable dataTable = 1;
  map<string, string> metadata = 2;
  repeated Exception exceptions = 3;
}
```

**Metadata Includes:**
- Execution time per segment
- Number of documents scanned
- Number of entries scanned
- Index usage statistics

**Error Handling:**
- Partial failures are reported
- Broker can proceed with partial results
- Exceptions are propagated to client

### 7. Result Merging (Broker)

**Merge Phase:**
```java
// Reduce results from all servers
BrokerReduceService reduceService = new BrokerReduceService();
ResultTable finalResult = reduceService.reduce(brokerRequest, serverResponses);
```

**Merge Operations:**
- **Aggregations**: Combine partial aggregates
  - COUNT, SUM: Simple addition
  - AVG: Weighted average
  - MIN/MAX: Compare values
  - DISTINCT: Union sets
  - Percentiles: Merge TDigest structures

- **Group By**: Merge and re-aggregate groups
  - Hash-based merging
  - Trim to final LIMIT

- **Order By**: Global sorting
  - Priority queue for TOP K
  - Full sort if needed

**Response Formatting:**
```java
// Format as JSON or SQL result set
String response = _responseFormatter.format(
    finalResult,
    queryRequest.getResponseFormat()
);
```

### 8. Response Delivery (Broker → Client)

**HTTP Response:**
```json
{
  "resultTable": {
    "dataSchema": {
      "columnNames": ["country", "count"],
      "columnDataTypes": ["STRING", "LONG"]
    },
    "rows": [
      ["US", 12345],
      ["UK", 6789]
    ]
  },
  "numDocsScanned": 1000000,
  "numEntriesScannedInFilter": 50000,
  "numEntriesScannedPostFilter": 2000,
  "totalDocs": 10000000,
  "timeUsedMs": 145,
  "segmentStatistics": [],
  "exceptions": []
}
```

## Performance Optimizations

### Index Selection
1. **Inverted Index**: Fast filtering on low-cardinality columns
2. **Sorted Index**: Range queries and sorted operations
3. **Range Index**: Numeric range filtering
4. **Star-Tree Index**: Pre-aggregated results
5. **Bloom Filter**: Quick existence checks

### Parallelization
- Segment-level parallelism (multiple segments per server)
- Server-level parallelism (multiple servers)
- Operator-level parallelism (within segment)

### Pruning
- **Time-based pruning**: Skip segments outside time range
- **Metadata pruning**: Use min/max values
- **Partition pruning**: Skip partitions based on predicate
- **Column pruning**: Only load required columns

### Caching
- **Dictionary cache**: Keep dictionaries in memory
- **Forward index cache**: Recently accessed columns
- **Query result cache**: Cache identical queries

## Query Tracing

Enable tracing for debugging:
```sql
SELECT /*+ trace */ * FROM myTable WHERE country = 'US'
```

Trace output includes:
- Query plan
- Segment execution times
- Index usage
- Row counts at each operator

## Monitoring Metrics

Key metrics to monitor:
- `query.latency`: End-to-end query time
- `broker.scatter.time`: Time to scatter queries
- `server.execution.time`: Server-side execution time
- `broker.reduce.time`: Result merge time
- `segments.queried`: Number of segments accessed
- `documents.scanned`: Documents processed

## Common Bottlenecks

1. **Too many segments scanned**: Improve time-based pruning
2. **Full table scans**: Add indexes on filter columns
3. **Large group by cardinality**: Use star-tree indexes
4. **Network overhead**: Enable compression
5. **Slow merging**: Reduce result set size with LIMIT

## Related Documentation

- [Segment Architecture](./components.md#segments)
- [Index Types](../users/indexing.md)
- [Query Tuning Guide](../operators/performance-tuning.md)
