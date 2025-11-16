# Understanding Apache Pinot: Architecture and Core Concepts

**Analysis based on commit: `80062305e3adc0f822123fcc2e52e680be1f336d`**

## Introduction

Apache Pinot is a real-time distributed OLAP datastore designed to deliver scalable, low-latency analytics with high concurrency. Born at LinkedIn and Uber, Pinot powers user-facing analytics applications that demand sub-second query responses across petabyte-scale datasets. This post explores Pinot's architecture, core design decisions, and the fundamental abstractions that enable its impressive performance characteristics.

## The Problem Domain

Traditional OLAP systems face a critical challenge: balancing freshness, scale, and latency. Pinot addresses this by:

- **Real-time freshness**: Sub-second data availability from streaming sources
- **Massive scale**: Petabyte datasets with horizontal scalability
- **Low latency**: P90 query latencies in tens of milliseconds
- **High concurrency**: Hundreds of thousands of queries per second

These requirements drive Pinot's architectural decisions, from its column-oriented storage to its distributed query execution model.

## High-Level Architecture

Pinot employs a **shared-nothing distributed architecture** with four primary component types:

```
┌─────────────────────────────────────────────────────────────┐
│                        ZooKeeper                             │
│                  (Cluster Coordination)                      │
└─────────────────────────────────────────────────────────────┘
         │                    │                    │
    ┌────▼────┐          ┌───▼────┐          ┌────▼─────┐
    │Controller│          │ Broker │          │  Server  │
    │(Metadata)│          │(Router)│          │  (Data)  │
    └────┬────┘          └───┬────┘          └────┬─────┘
         │                   │                     │
    ┌────▼────────────────────────────────────────▼─────┐
    │              Apache Helix (State)                  │
    └────────────────────────────────────────────────────┘
```

### Controller: The Metadata Manager

The Controller serves as the cluster's control plane, managing metadata and orchestrating cluster operations.

**Core Responsibilities:**
- Table and schema lifecycle management via REST API
- Segment assignment and rebalancing across servers
- Periodic maintenance tasks (retention, validation, rebalancing)
- Controller leader election for high availability

**Key Implementation:** [`BaseControllerStarter.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-controller/src/main/java/org/apache/pinot/controller/BaseControllerStarter.java)

The Controller leverages **Apache Helix** for cluster management, allowing it to:
- Define cluster resources (tables, segments)
- Specify ideal state for resource distribution
- React to cluster topology changes
- Handle node failures and recoveries

### Broker: The Query Router

Brokers serve as the query gateway, handling SQL parsing, optimization, routing, and result aggregation.

**Query Flow:**
1. **Parse & Validate**: SQL query parsed using Apache Calcite
2. **Optimize**: Query rewriting and optimization (RLS filters, predicate pushdown)
3. **Route**: Determine target servers and segments based on Helix state
4. **Scatter**: Send sub-queries to servers
5. **Gather**: Aggregate partial results from servers
6. **Return**: Final result to client

**Key Implementation:** [`BaseBrokerStarter.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-broker/src/main/java/org/apache/pinot/broker/broker/helix/BaseBrokerStarter.java)

Pinot supports **two query engines**:
- **V1 (Single-Stage)**: Simple scatter-gather for aggregations
- **V2 (Multi-Stage)**: Distributed execution with joins and complex operations

### Server: The Query Executor and Data Host

Servers are the workhorses of Pinot, hosting data segments and executing queries locally.

**Dual Personality:**
- **Offline Servers**: Host immutable segments from batch ingestion
- **Realtime Servers**: Host mutable segments, consuming from streams

**Key Responsibilities:**
- Segment lifecycle management (OFFLINE → CONSUMING → ONLINE)
- Local query execution using operator trees
- Real-time data consumption from Kafka/Pulsar/Kinesis
- Upsert and deduplication support

**Key Implementation:** [`BaseServerStarter.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-server/src/main/java/org/apache/pinot/server/starter/helix/BaseServerStarter.java)

### Minion: The Background Task Worker

Minions handle asynchronous maintenance tasks that don't fit the request-response model.

**Common Tasks:**
- Segment compaction and merge
- Data purge for retention policies
- Complex data transformations
- Segment conversion and reindexing

**Key Implementation:** [`BaseMinionStarter.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-minion/src/main/java/org/apache/pinot/minion/BaseMinionStarter.java)

## Core Abstractions

### Segment: The Unit of Data

Pinot's fundamental data unit is the **segment**—a horizontal shard of table data stored in a columnar format.

**Segment Hierarchy:**

```java
IndexSegment (interface)
├── ImmutableSegment (offline data)
│   └── ImmutableSegmentImpl
└── MutableSegment (real-time data)
    └── MutableSegmentImpl
```

**Design Decision:** Segments are self-contained with:
- Column data (forward indexes)
- Optional indexes (inverted, range, text, bloom filter, etc.)
- Metadata (cardinality, min/max values, data types)
- Star-tree pre-aggregations (optional)

This design enables:
- **Parallel processing**: Each segment processed independently
- **Independent deployment**: Segments can be added/removed without downtime
- **Flexible replication**: Different replication factors per table
- **Efficient pruning**: Segment metadata enables skip without loading data

### Table: Logical Data Container

A **table** in Pinot is a logical collection of segments with a defined schema.

**Three Table Types:**

1. **Offline Table**: Batch-ingested, immutable segments
2. **Realtime Table**: Stream-ingested, mutable then immutable segments
3. **Hybrid Table**: Combines offline + realtime for comprehensive time coverage

**Configuration Example:**
```json
{
  "tableName": "userEvents",
  "tableType": "REALTIME",
  "segmentsConfig": {
    "replication": "3",
    "retentionTimeUnit": "DAYS",
    "retentionTimeValue": "7"
  },
  "tenants": {
    "broker": "DefaultTenant",
    "server": "DefaultTenant"
  },
  "indexingConfig": {
    "invertedIndexColumns": ["userId", "eventType"],
    "rangeIndexColumns": ["timestamp"]
  }
}
```

### Schema: Data Structure Definition

Schemas define the table structure with strongly-typed columns.

**Column Types:**
- **Dimension**: Attributes for filtering and grouping (strings, numbers)
- **Metric**: Numeric values for aggregation
- **DateTime**: Time columns (can be dimension or metric)
- **Complex**: JSON, Bytes, Arrays

**Multi-Value Support:** Columns can store arrays (e.g., `tags: ["sports", "news", "tech"]`)

## Key Design Decisions and Trade-offs

### 1. Column-Oriented Storage

**Decision**: Store data column-by-column rather than row-by-row.

**Rationale:**
- OLAP queries typically access few columns but many rows
- Better compression ratios (similar values together)
- Vectorized processing opportunities
- Independent column indexing

**Trade-off:** Row-level operations (updates, point lookups) are less efficient.

### 2. Apache Helix for Cluster Management

**Decision**: Use Helix as the cluster coordination framework.

**Rationale:**
- Battle-tested at LinkedIn across multiple systems
- State machine model fits segment lifecycle perfectly
- Built-in leader election, partitioning, and rebalancing
- Decouples application logic from cluster coordination

**Trade-off:** Additional complexity and ZooKeeper dependency.

**Reference:** Helix manages state transitions in [`SegmentOnlineOfflineStateModelFactory.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-server/src/main/java/org/apache/pinot/server/starter/helix/SegmentOnlineOfflineStateModelFactory.java)

### 3. Pluggable Architecture (SPI Pattern)

**Decision**: Core functionality exposed via Service Provider Interfaces.

**Key SPIs:**
- **PinotFS**: File system abstraction (S3, HDFS, ADLS, GCS)
- **StreamConsumer**: Streaming platform integration (Kafka, Pulsar, Kinesis)
- **InputFormat**: Data format readers (Avro, Parquet, ORC, JSON, CSV)
- **IndexPlugin**: Custom index types
- **AuthProvider**: Authentication mechanisms

**Rationale:**
- Extensibility without core modifications
- Third-party integrations without code changes
- Cloud-agnostic design
- Open-closed principle

**Trade-off:** Complexity in plugin discovery and classloader isolation.

**Reference:** [`PinotFS.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-spi/src/main/java/org/apache/pinot/spi/filesystem/PinotFS.java) demonstrates the SPI pattern with `@InterfaceAudience.Public` and `@InterfaceStability.Stable` annotations.

### 4. Off-Heap Memory Management

**Decision**: Leverage off-heap memory for segment data via MMAP and DirectByteBuffers.

**Rationale:**
- Predictable memory usage (no GC pauses)
- Operating system manages paging efficiently
- Larger memory footprint than available heap
- Share memory across JVM processes

**Trade-off:** Manual memory management complexity and potential SEGFAULT risks.

**Reference:** [`PinotDataBuffer.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-segment-spi/src/main/java/org/apache/pinot/segment/spi/memory/PinotDataBuffer.java) provides the abstraction with global tracking:

```java
private static final AtomicLong DIRECT_BUFFER_COUNT = new AtomicLong();
private static final AtomicLong DIRECT_BUFFER_USAGE = new AtomicLong();
private static final AtomicLong MMAP_BUFFER_COUNT = new AtomicLong();
private static final AtomicLong MMAP_BUFFER_USAGE = new AtomicLong();
```

### 5. Segment Completion Protocol

**Decision**: Distributed consensus protocol for real-time segment commitment.

**Rationale:**
- Multiple servers consume same partition (replication)
- Consistency requires synchronized commit
- Prevent data loss or duplication
- Handle server failures during consumption

**Trade-off:** Increased complexity and latency for segment finalization.

The protocol ensures all replicas agree on:
- Final offset
- Record count
- Segment metadata

## Module Organization

Pinot's codebase is organized into 23+ Maven modules:

**Core Modules:**
- `pinot-spi` - Service Provider Interfaces
- `pinot-segment-spi` - Segment abstractions
- `pinot-segment-local` - Local segment implementations
- `pinot-common` - Shared utilities and data structures
- `pinot-core` - Query execution engine

**Component Modules:**
- `pinot-controller` - Cluster metadata management
- `pinot-broker` - Query routing and aggregation
- `pinot-server` - Data hosting and query execution
- `pinot-minion` - Background task processing

**Integration Modules:**
- `pinot-plugins` - 40+ plugin modules (filesystems, streams, formats)
- `pinot-connectors` - Spark and Flink connectors
- `pinot-clients` - Java client, JDBC driver, CLI tools

**Query Engine Modules:**
- `pinot-query-planner` - Multi-stage query planning (Calcite-based)
- `pinot-query-runtime` - Distributed query execution

This modular structure enables:
- Independent versioning and release cycles
- Selective dependency inclusion
- Clear API boundaries
- Parallel development across teams

## Technology Stack

Pinot builds on a robust technology foundation:

**Cluster Management:**
- Apache Helix 1.3.2 (coordination)
- Apache ZooKeeper 3.9.4 (distributed state)

**Query Processing:**
- Apache Calcite 1.40.0 (SQL parsing, optimization)
- Apache Lucene 9.12.0 (text indexing)

**Data Formats:**
- Apache Avro 1.12.1
- Apache Parquet 1.16.0
- Apache ORC 1.9.7
- Apache Arrow 18.3.0

**Streaming:**
- Apache Kafka (2.8.2 / 3.9.1)
- Apache Pulsar 4.0.7
- AWS Kinesis SDK

**Networking:**
- Netty 4.1.122 (async I/O)
- Jersey 2.47 (REST framework)
- gRPC (multi-stage queries)

**Storage & Compression:**
- Snappy 1.1.10.8
- Zstandard 1.5.7
- LZ4 1.8.0
- RoaringBitmap (inverted indexes)

## Key Takeaways

1. **Distributed by Design**: Pinot's architecture assumes distribution from the ground up, with clear component roles and Helix-based coordination.

2. **Column-Oriented for OLAP**: The columnar storage model optimizes for analytical query patterns—reading many rows but few columns.

3. **Pluggable Extensibility**: The SPI pattern enables ecosystem growth without core changes, supporting diverse cloud environments and data sources.

4. **Real-time First**: Unlike batch-focused OLAP systems, Pinot treats real-time ingestion as a first-class citizen with sophisticated stream consumption and segment management.

5. **Performance Through Off-Heap**: Aggressive use of off-heap memory provides predictable performance under heavy load, avoiding GC-related latency spikes.

6. **Separation of Concerns**: Clear boundaries between components (controller, broker, server, minion) enable independent scaling and fault isolation.

## What's Next?

In the next post, we'll dive deep into Pinot's query processing pipeline—from SQL parsing through distributed execution to result aggregation. We'll explore the operator tree model, multi-stage query engine, and the optimizations that enable millisecond-latency queries.

## Further Reading

- [Apache Pinot Documentation](https://docs.pinot.apache.org)
- [Apache Helix Architecture](https://helix.apache.org)
- [Pinot Architecture Overview](https://docs.pinot.apache.org/basics/architecture)

---

*This analysis is based on Apache Pinot commit `80062305e3adc0f822123fcc2e52e680be1f336d`. Code references link to the specific commit for stability.*
