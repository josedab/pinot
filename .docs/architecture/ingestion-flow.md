# Data Ingestion Flow

This document describes how data flows into Apache Pinot for both batch (offline) and streaming (realtime) ingestion.

## Ingestion Types

### 1. Batch Ingestion (OFFLINE Tables)

Batch ingestion is used for historical data that doesn't change frequently.

```mermaid
graph LR
    A[Data Source<br/>HDFS/S3/Local] --> B[Segment Builder]
    B --> C[Segment Upload]
    C --> D[Controller]
    D --> E[Segment Store]
    D --> F[ZooKeeper]
    F --> G[Server]
    G --> E
    E --> H[Query Ready]
```

**Flow Steps:**

1. **Data Extraction**: Read from source (HDFS, S3, database)
2. **Segment Creation**: Build columnar segments
3. **Segment Upload**: Push to controller
4. **Segment Assignment**: Controller assigns to servers
5. **Segment Download**: Servers download and load segments
6. **Ready for Queries**: Segments become queryable

### 2. Streaming Ingestion (REALTIME Tables)

Streaming ingestion consumes data from message queues in real-time.

```mermaid
graph LR
    A[Kafka Topic] --> B[Server<br/>Consumer]
    B --> C[In-Memory<br/>Mutable Segment]
    C --> D[Segment<br/>Commit]
    D --> E[Immutable<br/>Segment]
    E --> F[Query Ready]
```

**Flow Steps:**

1. **Stream Consumption**: Servers consume from Kafka/Kinesis
2. **In-Memory Buffering**: Rows accumulated in mutable segment
3. **Segment Completion**: After threshold (time/rows/size)
4. **Segment Commit**: Convert to immutable segment
5. **Persistence**: Save to deep storage
6. **New Segment**: Start consuming into new mutable segment

## Batch Ingestion Details

### Segment Creation

**Using Standalone Segment Builder:**

```bash
# Build segment from CSV
bin/pinot-admin.sh CreateSegment \
  -dataDir /path/to/data \
  -format CSV \
  -outDir /path/to/segments \
  -tableName myTable_OFFLINE \
  -segmentName myTable_2025-01-16 \
  -schemaFile /path/to/schema.json \
  -tableConfigFile /path/to/tableConfig.json
```

**Using Hadoop Job:**

```java
// Distributed segment creation using Hadoop
SegmentCreationJob job = new SegmentCreationJob(
    inputPath,      // HDFS input path
    outputPath,     // Segment output path
    tableName,
    schema,
    tableConfig
);

job.run();  // Launches MapReduce job
```

**Segment Creation Process:**

1. **Data Reading**: Parse input format (CSV, JSON, Avro, Parquet)
2. **Schema Validation**: Validate against table schema
3. **Transformation**: Apply transformations and filters
4. **Dictionary Building**: Create dictionaries for columns
5. **Index Creation**: Build configured indexes
6. **Segment Writing**: Write columnar segment to disk
7. **Metadata Generation**: Create segment metadata file

### Segment Upload

**Push to Controller:**

```bash
# Upload segment to controller
curl -X POST \
  -F file=@myTable_2025-01-16.tar.gz \
  http://controller:9000/segments
```

**Controller Processing:**

```java
// Controller receives segment
@POST
@Path("/segments")
public Response uploadSegment(@FormDataParam("file") InputStream stream) {
  // 1. Validate segment
  SegmentMetadata metadata = validateSegment(stream);

  // 2. Store in deep storage (S3/HDFS/local)
  String segmentPath = _segmentStore.upload(stream, metadata);

  // 3. Update ZooKeeper with segment metadata
  _helixResourceManager.addNewSegment(tableName, metadata, segmentPath);

  // 4. Trigger segment assignment
  _helixResourceManager.assignSegment(tableName, segmentName);

  return Response.ok().build();
}
```

### Segment Assignment

**Helix-Based Assignment:**

```mermaid
graph TB
    A[Controller] --> B[Helix Rebalancer]
    B --> C[Assignment Strategy]
    C --> D{Strategy Type}
    D -->|Balanced| E[Even Distribution]
    D -->|Replica Group| F[Replica-Aware]
    D -->|Partition| G[Partition-Aware]
    E --> H[Update Ideal State]
    F --> H
    G --> H
    H --> I[ZooKeeper]
    I --> J[Servers Get Assignment]
```

**Assignment Strategies:**

1. **BalancedSegmentAssignmentStrategy**: Evenly distribute segments
2. **ReplicaGroupSegmentAssignmentStrategy**: Group replicas together
3. **PartitionAwareSegmentAssignmentStrategy**: Respect partitioning

### Segment Loading (Server)

**Server Segment Load Flow:**

```java
// Server detects new segment assignment
public void onExternalViewChange(ExternalView externalView) {
  List<String> segmentsToLoad = getNewSegments(externalView);

  for (String segmentName : segmentsToLoad) {
    // 1. Download from deep storage
    File segmentFile = downloadSegment(segmentName);

    // 2. Uncompress if needed
    File segmentDir = uncompress(segmentFile);

    // 3. Load into memory (MMAP or off-heap)
    ImmutableSegment segment = loadSegment(segmentDir);

    // 4. Add to queryable segments
    _instanceDataManager.addSegment(segment);

    // 5. Update state in ZooKeeper
    updateSegmentState(segmentName, SegmentState.ONLINE);
  }
}
```

## Streaming Ingestion Details

### Real-Time Consumption

**Consumer Configuration:**

```json
{
  "tableName": "myTable_REALTIME",
  "tableType": "REALTIME",
  "segmentsConfig": {
    "replication": "2",
    "replicasPerPartition": "2"
  },
  "tableIndexConfig": {
    "streamConfigs": {
      "streamType": "kafka",
      "stream.kafka.topic.name": "myTopic",
      "stream.kafka.broker.list": "localhost:9092",
      "stream.kafka.consumer.type": "lowLevel",
      "stream.kafka.consumer.factory.class.name":
        "org.apache.pinot.plugin.stream.kafka20.KafkaConsumerFactory",
      "stream.kafka.decoder.class.name":
        "org.apache.pinot.plugin.stream.kafka.KafkaJSONMessageDecoder",
      "realtime.segment.flush.threshold.rows": "100000",
      "realtime.segment.flush.threshold.time": "6h"
    }
  }
}
```

### Consuming Segment States

```mermaid
stateDiagram-v2
    [*] --> CONSUMING: Start consumption
    CONSUMING --> ONLINE: Segment completed
    ONLINE --> [*]: Segment immutable

    CONSUMING --> CONSUMING: Indexing rows

    note right of CONSUMING
        In-memory mutable segment
        Actively consuming from stream
    end note

    note right of ONLINE
        Immutable segment
        Persisted to disk
        Queryable
    end note
```

### Segment Completion Protocol

**Low-Level Consumer (LLC) Completion:**

```java
// When segment reaches threshold
public void completeSegment(String segmentName) {
  // 1. Pause consumption
  _consumer.pause();

  // 2. Build final segment
  MutableSegment mutableSegment = _realtimeTableDataManager
      .acquireSegment(segmentName);

  // 3. Convert to immutable segment
  ImmutableSegment immutableSegment = mutableSegment.convert();

  // 4. Upload to deep storage
  String downloadUrl = uploadSegment(immutableSegment);

  // 5. Commit to controller
  SegmentCompletionProtocol.Response response =
      commitSegment(segmentName, downloadUrl, offset);

  // 6. Replace mutable with immutable
  _realtimeTableDataManager.replaceSegment(
      segmentName, immutableSegment);

  // 7. Start new consuming segment
  startNewConsumingSegment(nextSegmentName, nextOffset);

  // 8. Resume consumption
  _consumer.resume();
}
```

**Completion Protocol Steps:**

1. **SegmentConsumed**: Server notifies controller
2. **CommitStart**: Controller coordinates commit
3. **SegmentUpload**: Servers upload segment
4. **CommitEnd**: Controller finalizes commit
5. **NewSegment**: Controller creates next consuming segment

### Stream-Level High Availability

**Consumer Fault Tolerance:**

```mermaid
graph TB
    A[Partition 0] --> B[Server 1 - Replica 1]
    A --> C[Server 2 - Replica 2]

    D[Partition 1] --> E[Server 3 - Replica 1]
    D --> F[Server 4 - Replica 2]

    B -.->|Failure| G[Controller]
    G -->|Reassign| H[Server 5]
    A -->|Resume| H
```

**Failure Handling:**

1. **Server Crash**: Controller detects via Helix
2. **Segment Reassignment**: Assign partition to healthy server
3. **Offset Recovery**: Resume from last committed offset
4. **Catchup**: New server catches up to current offset

## Ingestion Pipelines

### Batch Pipeline with Minion

```mermaid
graph TB
    A[Raw Data<br/>S3/HDFS] --> B[Minion Task]
    B --> C[Segment Build]
    C --> D[Segment Upload]
    D --> E[Controller]
    E --> F[Server Assignment]

    G[Scheduler] -->|Daily| B
    H[Retention Task] -->|Cleanup| E
```

**Minion Tasks:**

- **SegmentGenerationAndPushTask**: Build and upload segments
- **MergeRollupTask**: Merge small segments
- **RealtimeToOfflineSegmentsTask**: Convert realtime to offline
- **PurgeTask**: Delete old segments

### Lambda Architecture Pattern

```mermaid
graph TB
    A[Data Stream] --> B[Realtime Table]
    A --> C[Kafka Archive]

    C --> D[Batch Job]
    D --> E[Offline Table]

    B --> F[Query Layer]
    E --> F

    G[Retention] -->|7 days| B
    H[Retention] -->|Forever| E
```

**Use Case**: Keep 7 days in realtime, historical data in offline

## Data Transformations

### Ingestion Transformations

```json
{
  "tableIndexConfig": {
    "transformConfigs": [
      {
        "columnName": "hoursSinceEpoch",
        "transformFunction": "toEpochHours(timestamp)"
      },
      {
        "columnName": "country",
        "transformFunction": "UPPER(countryCode)"
      }
    ]
  }
}
```

**Supported Functions:**

- Time: `toEpochHours()`, `toEpochDays()`, `fromDateTime()`
- String: `UPPER()`, `LOWER()`, `REGEXP_REPLACE()`
- JSON: `jsonExtractScalar()`, `jsonExtractKey()`
- Groovy: Custom Groovy expressions

### Complex Event Processing

```json
{
  "ingestionConfig": {
    "filterConfig": {
      "filterFunction": "Groovy({country == 'US' && value > 100}, country, value)"
    },
    "aggregationConfigs": [
      {
        "columnName": "hourlySum",
        "aggregationFunction": "SUM(value)"
      }
    ]
  }
}
```

## Monitoring Ingestion

### Key Metrics

**Batch Ingestion:**
- `segment.build.time`: Time to create segment
- `segment.upload.time`: Upload duration
- `segment.download.time`: Server download time

**Streaming Ingestion:**
- `realtime.offset.lag`: Consumer lag behind stream
- `realtime.ingestion.rate`: Rows/second consumed
- `realtime.consumption.exceptions`: Error count
- `realtime.segment.completion.time`: Time to commit

### Health Checks

```bash
# Check consuming segments
curl http://controller:9000/tables/myTable_REALTIME/consumingSegments

# Check segment status
curl http://controller:9000/segments/myTable/states
```

## Best Practices

1. **Batch Ingestion:**
   - Use distributed jobs (Spark/Hadoop) for large datasets
   - Partition data by time for better query performance
   - Build indexes during segment creation
   - Validate segments before upload

2. **Streaming Ingestion:**
   - Size consuming segments appropriately (100K-1M rows)
   - Use appropriate completion thresholds
   - Monitor consumer lag
   - Test backfill scenarios

3. **General:**
   - Use transformation functions for data normalization
   - Configure appropriate replication factor
   - Monitor segment sizes (100MB-500MB optimal)
   - Plan retention policies

## Troubleshooting

### Batch Ingestion Issues

**Problem**: Segment creation fails
- Check schema compatibility
- Validate data format
- Review transformation functions
- Check disk space

**Problem**: Segments not loading
- Verify deep storage accessibility
- Check server logs for errors
- Validate segment metadata
- Ensure sufficient server memory

### Streaming Issues

**Problem**: High consumer lag
- Increase server count
- Reduce segment completion threshold
- Optimize transformation functions
- Check network bandwidth

**Problem**: Segment completion failures
- Review controller logs
- Check ZooKeeper connectivity
- Verify deep storage write permissions
- Monitor disk space

## Related Documentation

- [Table Configuration](../users/table-config.md)
- [Schema Design](../users/schema-design.md)
- [Stream Ingestion](../operators/stream-ingestion.md)
- [Minion Tasks](../operators/minion-tasks.md)
