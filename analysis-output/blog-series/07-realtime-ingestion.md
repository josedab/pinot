# Real-Time Ingestion Architecture in Apache Pinot

**Analysis based on commit: `80062305e3adc0f822123fcc2e52e680be1f336d`**

## Introduction

Apache Pinot's real-time ingestion capability is what sets it apart from traditional OLAP systems. The ability to consume streaming data from Kafka, Pulsar, or Kinesis and make it queryable within seconds—while maintaining consistency across replicas and handling failures gracefully—is a remarkable engineering achievement. This post explores the real-time ingestion architecture, from stream consumption to segment completion, and the distributed protocols that ensure data consistency.

## Real-Time Table Architecture

### Segment Lifecycle

Real-time tables use a unique segment lifecycle that balances freshness with query efficiency:

```
Stream → CONSUMING Segment → ONLINE Segment → (optional) OFFLINE Segment
         (mutable)             (immutable)      (deep storage)

Timeline:
├─────────┬─────────┬─────────┬─────────┬─────────┤
│ Seg 0   │ Seg 1   │ Seg 2   │ Seg 3   │ Seg 4   │
│ ONLINE  │ ONLINE  │ ONLINE  │CONSUMING│   NEW   │
└─────────┴─────────┴─────────┴─────────┴─────────┘
  (imm.)    (imm.)    (imm.)    (mut.)    (future)
```

**State Transition Flow:**

```
1. NEW → CONSUMING
   - Server creates MutableSegment
   - Starts consuming from Kafka partition offset

2. CONSUMING → ONLINE (Segment Full)
   - Trigger: Row count or time threshold reached
   - Convert MutableSegment → ImmutableSegment
   - Persist to local disk
   - Upload to deep storage (optional)
   - Start new CONSUMING segment

3. ONLINE → DROPPED (Retention)
   - Trigger: Retention policy (e.g., 7 days)
   - Delete from local disk
   - Remove from segment assignment
```

### Partition Assignment

**Low-Level Consumer (LLC) Model:**

Each Kafka partition is assigned to specific server instances:

```
Kafka Topic: "events" (3 partitions)
Pinot Servers: 6 instances
Replication: 2

Assignment:
┌───────────────┬────────────────────────┐
│ Kafka Part    │ Pinot Servers          │
├───────────────┼────────────────────────┤
│ Partition 0   │ Server-0, Server-3     │
│ Partition 1   │ Server-1, Server-4     │
│ Partition 2   │ Server-2, Server-5     │
└───────────────┴────────────────────────┘

Each server consumes independently
Segment names include partition ID for uniqueness
```

## Stream Consumption Architecture

### RealtimeSegmentDataManager

**Core Component** ([`RealtimeSegmentDataManager.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-core/src/main/java/org/apache/pinot/core/data/manager/realtime/RealtimeSegmentDataManager.java)):

```java
public class RealtimeSegmentDataManager implements SegmentDataManager {

  // Consumption states
  private enum State {
    INITIAL_CONSUMING,  // First segment, consume from configured offset
    CATCHING_UP,        // Behind, consume as fast as possible
    HOLDING,            // Caught up, pace consumption to avoid frequent commits
    COMMITTING,         // Finalizing segment, preparing to commit
    COMMITTED,          // Segment finalized and uploaded
    ERROR               // Unrecoverable error
  }

  private volatile State _state = State.INITIAL_CONSUMING;
  private final StreamConsumer _consumer;
  private final MutableSegment _segment;

  /**
   * Main consumption loop (runs in dedicated thread)
   */
  @Override
  public void run() {
    try {
      while (!_shouldStop) {
        switch (_state) {
          case INITIAL_CONSUMING:
            initialConsume();
            break;

          case CATCHING_UP:
            catchUp();
            break;

          case HOLDING:
            hold();
            break;

          case COMMITTING:
            commit();
            break;

          case COMMITTED:
            return;  // Exit loop

          case ERROR:
            handleError();
            return;
        }
      }
    } catch (Exception e) {
      LOGGER.error("Consumption failed", e);
      _state = State.ERROR;
    }
  }

  /**
   * Consume messages and index into mutable segment
   */
  private void consumeMessages() {
    MessageBatch batch = _consumer.fetchMessages(
        _currentOffset,
        _currentOffset + _batchSize,
        _timeoutMs
    );

    for (StreamMessage message : batch.getMessages()) {
      try {
        // Decode message (Avro, JSON, etc.)
        GenericRow row = _recordTransformer.transform(
            _decoder.decode(message.getValue())
        );

        // Index into mutable segment
        boolean indexed = _segment.index(row, message.getMetadata());

        if (!indexed) {
          _numRowsErrored.incrementAndGet();
          LOGGER.warn("Failed to index row: {}", row);
        } else {
          _numRowsIndexed.incrementAndGet();
        }

        _currentOffset = message.getOffset() + 1;

      } catch (Exception e) {
        _numRowsErrored.incrementAndGet();
        _consecutiveErrorCount.incrementAndGet();

        if (_consecutiveErrorCount.get() > MAX_CONSECUTIVE_ERRORS) {
          _state = State.ERROR;
          throw new RuntimeException("Too many consecutive errors", e);
        }
      }
    }

    _consecutiveErrorCount.set(0);  // Reset on successful batch
  }

  /**
   * Check if segment should be committed
   */
  private boolean shouldCommit() {
    // Row count threshold
    if (_segment.getNumDocsIndexed() >= _maxRows) {
      return true;
    }

    // Time threshold
    long segmentAge = System.currentTimeMillis() - _segmentStartTime;
    if (segmentAge >= _maxTimeMs) {
      return true;
    }

    // Optimal segment size
    if (_optimalSegmentSize > 0 &&
        _segment.getNumDocsIndexed() >= _optimalSegmentSize) {
      return true;
    }

    return false;
  }
}
```

### Consumption Modes

**1. Initial Consuming:**
- First segment for this partition
- Start offset from configuration (e.g., `smallest`, `largest`, or specific offset)
- Consume as fast as possible

**2. Catching Up:**
- Current offset significantly behind latest offset
- Batch fetching with larger batch sizes
- Skip rate limiting to catch up faster

**3. Holding:**
- Caught up to near-real-time
- Smaller batches to avoid frequent commits
- Rate limiting to stabilize consumption

**4. Committing:**
- Segment full (row count or time threshold)
- Coordinate with replicas for consistent commit
- Finalize segment and upload

## Segment Completion Protocol

**Challenge:** Multiple servers consuming the same Kafka partition (for replication) must commit at the same offset to maintain consistency.

### Protocol Flow

```
Server-0 (Primary)      Controller            Server-3 (Replica)
     │                       │                        │
     ├─ segmentConsumed ────►│                        │
     │   (offset: 1000)      │                        │
     │                       ├─ HOLD ────────────────►│
     │                       │                        │
     │                       │◄─ segmentConsumed ─────┤
     │                       │   (offset: 1000)       │
     │                       │                        │
     │◄─── COMMIT ───────────┤                        │
     │                       │                        │
     ├─ segmentCommitStart ─►│                        │
     │                       ├─ COMMIT ──────────────►│
     │                       │                        │
     │                       │◄─ segmentCommitStart ──┤
     │                       │                        │
     ├─ segmentCommitEnd ───►│                        │
     │   (metadata)          │                        │
     │                       │◄─ segmentCommitEnd ────┤
     │                       │   (metadata)           │
     │                       │                        │
     │◄─── SUCCESS ──────────┤                        │
     │                       ├─ SUCCESS ─────────────►│
     └───────────────────────┴────────────────────────┘

Both servers committed at offset 1000 ✓
New CONSUMING segment starts at offset 1001
```

### Protocol States

**1. HOLDING:**
- Server has enough data to commit
- Waits for other replicas to catch up
- Controller tracks progress of all replicas

**2. COMMIT:**
- Controller determines all replicas ready
- Instructs servers to start commit process
- Servers stop consuming

**3. COMMIT_START:**
- Server converts MutableSegment → ImmutableSegment
- Builds all configured indexes
- Computes segment metadata

**4. COMMIT_END:**
- Server uploads segment to deep storage
- Reports metadata to controller
- Controller validates consistency across replicas

**5. SUCCESS or FAILURE:**
- If all replicas upload successfully → SUCCESS
- If any replica fails → FAILURE (retry or discard)

### Consistency Guarantees

**At-Least-Once Semantics:**
```
Server crashes before commit end:
- Segment not committed
- Offset not advanced
- Restart consumes from last committed offset
- May re-process some messages (duplicates possible)
```

**Exactly-Once (with Upsert):**
```
Enable upsert on primary key column:
- Duplicate messages with same key → latest wins
- Achieves exactly-once semantics at query time
- Slightly higher ingestion cost
```

## Mutable Segment Implementation

### In-Memory Data Structures

**MutableSegmentImpl** stores data in memory before segment completion:

```java
public class MutableSegmentImpl implements MutableSegment {

  // Dictionary per column (for dict-encoded columns)
  private final Map<String, MutableDictionary> _dictionaries;

  // Forward index per column
  private final Map<String, MutableForwardIndex> _forwardIndexes;

  // Inverted index per column (optional)
  private final Map<String, MutableInvertedIndex> _invertedIndexes;

  // Document ID allocator
  private final AtomicInteger _numDocsIndexed = new AtomicInteger(0);

  @Override
  public boolean index(GenericRow row, StreamMessageMetadata metadata) {
    int docId = _numDocsIndexed.getAndIncrement();

    for (FieldSpec fieldSpec : _schema.getAllFieldSpecs()) {
      String column = fieldSpec.getName();
      Object value = row.getValue(column);

      if (value == null && !fieldSpec.isNullable()) {
        return false;  // Reject row
      }

      if (_dictionaries.containsKey(column)) {
        // Dictionary-encoded column
        int dictId = _dictionaries.get(column).indexOf(value);
        _forwardIndexes.get(column).setDictId(docId, dictId);

        // Update inverted index
        if (_invertedIndexes.containsKey(column)) {
          _invertedIndexes.get(column).add(dictId, docId);
        }
      } else {
        // Raw value column
        _forwardIndexes.get(column).setRawValue(docId, value);
      }
    }

    // Update metrics
    _numBytesIndexed.addAndGet(estimateRowSize(row));

    return true;
  }
}
```

### Off-Heap Dictionary

**MutableOffHeapDictionary** uses off-heap memory for large dictionaries:

```java
public class MutableOffHeapDictionary implements MutableDictionary {
  private final OffHeapMutableBytesStore _bytesStore;
  private final Map<Object, Integer> _valueToId = new ConcurrentHashMap<>();

  @Override
  public int indexOf(Object value) {
    Integer dictId = _valueToId.get(value);

    if (dictId == null) {
      synchronized (this) {
        dictId = _valueToId.get(value);
        if (dictId == null) {
          // Add new value
          byte[] bytes = serialize(value);
          dictId = _bytesStore.add(bytes);
          _valueToId.put(value, dictId);
        }
      }
    }

    return dictId;
  }

  @Override
  public Object get(int dictId) {
    byte[] bytes = _bytesStore.get(dictId);
    return deserialize(bytes);
  }
}
```

**Benefits:**
- No GC pressure from large dictionaries
- Supports millions of unique values
- Memory-mapped for persistence

## Upsert Support

**Upsert Table Configuration:**

```json
{
  "tableName": "userProfiles",
  "tableType": "REALTIME",
  "segmentsConfig": {
    "replication": "3"
  },
  "tableIndexConfig": {
    "streamConfigs": { ... }
  },
  "upsertConfig": {
    "mode": "FULL",
    "partialUpsertStrategies": {
      "loginCount": "INCREMENT",
      "lastLoginTime": "MAX"
    },
    "comparisonColumn": "updatedTime",
    "hashFunction": "MURMUR3"
  }
}
```

### Upsert Implementation

**UpsertComparisonValue Tracking:**

```java
public class PartitionUpsertMetadataManager {
  // Primary key → (docId, comparisonValue)
  private final ConcurrentHashMap<Object, RecordLocation> _primaryKeyToRecordLocation;

  /**
   * Add or update record
   */
  public void addRecord(PrimaryKey pk, RecordLocation location,
                       Comparable comparisonValue) {
    RecordLocation existing = _primaryKeyToRecordLocation.get(pk);

    if (existing == null) {
      // New record
      _primaryKeyToRecordLocation.put(pk, location);
    } else {
      // Existing record - compare
      if (comparisonValue.compareTo(existing.getComparisonValue()) > 0) {
        // Newer record - update
        _primaryKeyToRecordLocation.put(pk, location);

        // Mark old location as deleted
        existing.getSegment().markDeleted(existing.getDocId());
      }
      // Else: older record, ignore
    }
  }

  /**
   * Check if record is valid (not replaced)
   */
  public boolean isRecordValid(PrimaryKey pk, RecordLocation location) {
    RecordLocation current = _primaryKeyToRecordLocation.get(pk);
    return current != null && current.equals(location);
  }
}
```

**Query Time Filtering:**

```java
// During query execution
for (int docId : matchingDocs) {
  PrimaryKey pk = extractPrimaryKey(docId);

  if (!_upsertManager.isRecordValid(pk, new RecordLocation(segment, docId))) {
    continue;  // Skip deleted record
  }

  // Include record in results
  processRecord(docId);
}
```

**Trade-offs:**
- **Pros:** Exactly-once semantics, latest value guaranteed
- **Cons:** Memory overhead (primary key map), query overhead (validity check)

## Deduplication

Similar to upsert but simpler—only keep first occurrence:

```java
public class PartitionDedupMetadataManager {
  private final ConcurrentHashSet<Object> _seenPrimaryKeys;

  public boolean isDuplicate(PrimaryKey pk) {
    return !_seenPrimaryKeys.add(pk);  // Returns false if already exists
  }
}

// During indexing
if (_dedupManager.isDuplicate(primaryKey)) {
  _numRowsDropped.incrementAndGet();
  continue;  // Skip duplicate
}

_segment.index(row);
```

## Stream Consumer Coordination

**Problem:** Multiple threads consuming from same partition causes conflicts.

**Solution:** Semaphore-based coordination:

```java
public class PartitionGroupConsumer {
  // One semaphore per partition
  private final Map<Integer, Semaphore> _partitionLocks = new ConcurrentHashMap<>();

  public void consume(int partition) {
    Semaphore lock = _partitionLocks.computeIfAbsent(partition,
        k -> new Semaphore(1));

    try {
      lock.acquire();  // Wait if another thread consuming

      // Safe to consume now
      MessageBatch batch = _consumer.fetchMessages(partition);
      processBatch(batch);

    } finally {
      lock.release();
    }
  }
}
```

## Metrics and Monitoring

**Comprehensive Real-Time Metrics:**

```java
// Consumption metrics
ServerMetrics.addMeteredTableValue(tableName,
    ServerMeter.REALTIME_ROWS_CONSUMED, numRows);

ServerMetrics.addMeteredTableValue(tableName,
    ServerMeter.REALTIME_ROWS_INDEXED, numIndexed);

ServerMetrics.addMeteredTableValue(tableName,
    ServerMeter.REALTIME_ROWS_ERRORED, numErrored);

ServerMetrics.addValueToTableGauge(tableName,
    ServerGauge.REALTIME_CONSUMPTION_LAG_MS, lagMs);

ServerMetrics.addValueToTableGauge(tableName,
    ServerGauge.REALTIME_CONSUMPTION_OFFSET_LAG, offsetLag);

// Segment metrics
ServerMetrics.addValueToTableGauge(tableName,
    ServerGauge.SEGMENT_COUNT, segmentCount);

ServerMetrics.addValueToTableGauge(tableName,
    ServerGauge.CONSUMING_SEGMENT_COUNT, consumingCount);
```

**Exposed Metrics:**
- Consumption rate (rows/sec)
- Consumption lag (time and offset)
- Error rate
- Segment count (CONSUMING vs ONLINE)
- Memory usage per segment

## Error Handling and Recovery

### Circuit Breaker

```java
private static final int MAX_CONSECUTIVE_ERRORS = 5;
private int _consecutiveErrorCount = 0;

private void handleConsumeError(Exception e) {
  _consecutiveErrorCount++;

  LOGGER.error("Consumption error (count: {}): {}",
      _consecutiveErrorCount, e.getMessage());

  if (_consecutiveErrorCount >= MAX_CONSECUTIVE_ERRORS) {
    _state = State.ERROR;
    LOGGER.error("Circuit breaker triggered - entering ERROR state");

    // Notify controller of error
    notifyControllerOfError();

    // Stop consumption
    _shouldStop = true;
  } else {
    // Exponential backoff
    long backoffMs = (long) Math.pow(2, _consecutiveErrorCount) * 1000;
    backoffMs = Math.min(backoffMs, 30000);  // Cap at 30 seconds

    try {
      Thread.sleep(backoffMs);
    } catch (InterruptedException ie) {
      Thread.currentThread().interrupt();
    }
  }
}
```

### Automatic Recovery

**Helix State Transition Retry:**

```
ERROR state detected by Helix
    ↓
Controller triggers OFFLINE transition
    ↓
Wait for error condition to clear
    ↓
Controller triggers ONLINE transition
    ↓
New segment starts consuming
```

**Manual Recovery:**

```bash
# Reset segment to start consuming from specific offset
curl -X POST http://controller:9000/segments/resetSegment \
  -d '{"tableName": "events", "segmentName": "events__0__1__...", "offset": 1000000}'

# Force segment commit
curl -X POST http://controller:9000/segments/forceCommit \
  -d '{"tableName": "events", "segmentName": "events__0__1__..."}'
```

## Performance Optimizations

### 1. Batch Indexing

```java
// Instead of indexing row-by-row
for (StreamMessage message : batch) {
  _segment.index(decode(message));
}

// Batch index for better throughput
List<GenericRow> rows = batch.stream()
    .map(this::decode)
    .collect(Collectors.toList());

_segment.indexBatch(rows);  // Vectorized operations
```

### 2. Asynchronous Upload

```java
// During segment commit
CompletableFuture<Void> uploadFuture = CompletableFuture.runAsync(() -> {
  uploadSegmentToDeepStorage(segment);
}, _uploadExecutor);

// Continue processing while upload happens
startNewConsumingSegment();

// Wait for upload before reporting success
uploadFuture.join();
```

### 3. Segment Preloading

```java
// Preload next segment's data structures
if (_segment.getNumDocsIndexed() > 0.8 * _maxRows) {
  _nextSegment = createNextMutableSegment();
  // Warm up dictionaries, allocate buffers
}

// When commit time comes, quick swap
_currentSegment = _nextSegment;
_nextSegment = null;
```

## Key Takeaways

1. **State Machine Design**: Consumption states (INITIAL_CONSUMING, CATCHING_UP, HOLDING, COMMITTING) optimize for different scenarios.

2. **Segment Completion Protocol**: Distributed consensus ensures all replicas commit at same offset for consistency.

3. **Mutable Segments**: In-memory data structures with off-heap dictionaries balance performance and memory.

4. **Upsert & Deduplication**: Primary key tracking provides exactly-once semantics when needed.

5. **Error Recovery**: Circuit breaker pattern prevents cascading failures, exponential backoff for transient errors.

6. **Metrics-Driven**: Comprehensive instrumentation enables real-time monitoring of consumption health.

7. **Semaphore Coordination**: Prevents concurrent consumption from same partition.

8. **At-Least-Once by Default**: Simpler, faster; upsert adds exactly-once at query time.

9. **Asynchronous Uploads**: Segment uploads happen in background to minimize downtime.

10. **Helix Integration**: State transitions managed by Helix for automatic recovery.

## Conclusion

Apache Pinot's real-time ingestion architecture showcases sophisticated distributed systems engineering. From stream consumption to segment completion, every aspect is designed for reliability, consistency, and performance. The combination of state machines, distributed protocols, off-heap memory management, and comprehensive error handling enables Pinot to deliver sub-second data freshness while maintaining the query performance expected of an OLAP system.

This concludes our deep dive into Apache Pinot's architecture, patterns, and implementations. We hope this series has provided valuable insights into how Pinot achieves its impressive performance characteristics and serves as a reference for understanding or contributing to the project.

## Further Reading

- [Pinot Real-Time Ingestion](https://docs.pinot.apache.org/basics/data-import/pinot-stream-ingestion)
- [Segment Completion Protocol](https://docs.pinot.apache.org/operators/operating-pinot/segment-assignment)
- [Upsert Documentation](https://docs.pinot.apache.org/basics/data-import/upsert)

---

*This analysis is based on Apache Pinot commit `80062305e3adc0f822123fcc2e52e680be1f336d`. Code references link to the specific commit for stability.*
