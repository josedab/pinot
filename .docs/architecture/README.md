# Apache Pinot Architecture

This directory contains comprehensive architecture documentation for Apache Pinot.

## Architecture Overview

Apache Pinot is a distributed, column-oriented datastore designed for low-latency analytics on large-scale data. It follows a multi-component architecture with clear separation of concerns.

```mermaid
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

## Core Components

### Controller
- **Purpose**: Cluster metadata and coordination
- **Responsibilities**:
  - Table and schema management
  - Segment assignment and rebalancing
  - Helix resource management
  - Admin API endpoints
- **Key Classes**: `PinotHelixResourceManager`, `PinotHelixController`
- **Module**: `pinot-controller`

### Broker
- **Purpose**: Query routing and result aggregation
- **Responsibilities**:
  - SQL parsing and optimization
  - Query scatter to servers
  - Result merge and aggregation
  - Routing table management
- **Key Classes**: `BrokerRequestHandler`, `InstanceSelector`
- **Module**: `pinot-broker`

### Server
- **Purpose**: Data storage and query execution
- **Responsibilities**:
  - Segment loading and management
  - Query plan execution
  - Real-time data consumption
  - Index maintenance
- **Key Classes**: `InstanceDataManager`, `QueryExecutor`
- **Module**: `pinot-server`

### Minion
- **Purpose**: Offline data processing tasks
- **Responsibilities**:
  - Segment compaction and merging
  - Data retention and purging
  - Backfill operations
  - Index generation
- **Key Classes**: `MinionTaskManager`, `PinotTaskExecutor`
- **Module**: `pinot-minion`

## Data Flow

### Query Execution Flow
See [query-flow.md](./query-flow.md) for detailed query execution architecture.

1. Client sends SQL query to Broker
2. Broker parses and optimizes query
3. Broker scatters query to relevant Servers
4. Servers execute query on local segments
5. Servers return partial results to Broker
6. Broker merges results and returns to Client

### Ingestion Flow
See [ingestion-flow.md](./ingestion-flow.md) for detailed ingestion architecture.

1. Data arrives via batch (Hadoop) or streaming (Kafka)
2. Controller assigns segments to Servers
3. Servers consume and build segments
4. Segments are persisted and indexed
5. Segments become queryable

## Architecture Decisions

Key architectural decisions are documented as ADRs (Architecture Decision Records):

- [ADR-0001: Helix for Coordination](./decisions/0001-helix-for-coordination.md)
- [ADR-0002: Off-Heap Memory](./decisions/0002-off-heap-memory.md)
- [ADR-0003: Columnar Storage](./decisions/0003-columnar-storage.md)

## Module Structure

```
pinot-core/           - Core data structures and algorithms
pinot-segment-*/      - Segment format and indexing
pinot-query-*/        - Query processing and optimization
pinot-controller/     - Cluster management
pinot-broker/         - Query routing
pinot-server/         - Data serving
pinot-minion/         - Background tasks
pinot-common/         - Shared utilities
```

## Key Concepts

### Segments
Immutable columnar data files containing a subset of table data. Each segment includes:
- Dictionary-encoded columns
- Forward and inverted indexes
- Star-tree indexes (optional)
- Metadata and statistics

### Tables
Logical collections of segments. Two types:
- **OFFLINE**: Batch-loaded immutable data
- **REALTIME**: Stream-consumed mutable data

### Schemas
Define column names, types, and properties:
- Dimension columns (for filtering)
- Metric columns (for aggregation)
- DateTime columns (for time-based queries)

## External Dependencies

- **Apache Helix**: Cluster state management
- **Apache ZooKeeper**: Distributed coordination
- **Apache Kafka**: Stream ingestion (optional)
- **Hadoop/Spark**: Batch ingestion (optional)

## Further Reading

- [Container Architecture](./containers.md) - Detailed container-level view
- [Component Architecture](./components.md) - Component-level diagrams per module
- [Developer Documentation](../developer/getting-started.md)
