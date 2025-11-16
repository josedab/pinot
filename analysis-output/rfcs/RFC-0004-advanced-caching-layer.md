# RFC-0004: Advanced Caching Layer

**Status:** Draft
**Author:** AI Code Analysis System
**Created:** 2025-01-16
**Based on Commit:** `80062305e3adc0f822123fcc2e52e680be1f336d`

## Summary

This RFC proposes a multi-tier caching architecture for Apache Pinot to significantly reduce query latency for repeated queries and hot data. The proposal includes query result caching, segment-level caching, metadata caching, and intelligent cache warming strategies. Expected impact: 50-90% latency reduction for cache hits, 30-50% overall latency improvement for realistic workloads.

## Motivation

### Current State

Pinot has limited caching:
- Data block cache (query-scoped, not persistent)
- Operator chain cache (short TTL)
- No query result caching
- No cross-query segment caching
- No intelligent pre-warming

### Problems

1. **Repeated Queries Re-Execute Fully:**
   - Dashboard refreshes re-run same queries
   - Common aggregations (daily totals) recalculated
   - Real-time dashboards query same recent data repeatedly

2. **Cold Segment Loads:**
   - First query on segment loads from disk/S3 (slow)
   - Subsequent queries fast (OS page cache)
   - Evicted segments require reload

3. **Metadata Fetches:**
   - Schema, table config fetched repeatedly
   - Routing tables rebuilt on every query
   - Segment metadata re-read

### Impact

**Without Caching:**
- Cold query: 500-2000ms
- Warm query (OS cache): 50-200ms

**With Proposed Caching:**
- Cache hit: 5-20ms (10-100x faster)
- Cache miss: 50-200ms (same as current warm)

## Detailed Design

### 1. Query Result Cache

**Architecture:**

```
Query Request
    ↓
Cache Key Generation (SQL + timestamp window)
    ↓
Cache Lookup
    ├─ HIT → Return Cached Result (5-20ms)
    └─ MISS → Execute Query → Cache Result → Return
```

**Cache Key Generation:**

```java
public class QueryCacheKey {
  private final String _normalizedSql;
  private final long _timeWindowStart;
  private final long _timeWindowEnd;
  private final Map<String, String> _queryOptions;

  public static QueryCacheKey create(BrokerRequest request) {
    // Normalize SQL (remove whitespace, lowercase, sort predicates)
    String normalized = normalizeSql(request.getSql());

    // Determine time window for cache validity
    TimeRange timeRange = extractTimeRange(request);
    long windowStart = alignToTimeWindow(timeRange.getStart());
    long windowEnd = alignToTimeWindow(timeRange.getEnd());

    return new QueryCacheKey(normalized, windowStart, windowEnd,
        request.getQueryOptions());
  }

  private static long alignToTimeWindow(long timestamp) {
    // Align to 1-minute boundaries for better cache hit rate
    return (timestamp / 60000) * 60000;
  }

  @Override
  public boolean equals(Object o) {
    // SQL, time window, and options must match
  }

  @Override
  public int hashCode() {
    return Objects.hash(_normalizedSql, _timeWindowStart, _timeWindowEnd);
  }
}
```

**Cache Implementation:**

```java
public class QueryResultCache {
  private final LoadingCache<QueryCacheKey, QueryResult> _cache;

  public QueryResultCache(int maxSizeMB, int ttlMinutes) {
    _cache = CacheBuilder.newBuilder()
        .maximumWeight(maxSizeMB * 1024 * 1024)  // MB to bytes
        .weigher((QueryCacheKey k, QueryResult v) -> estimateSize(v))
        .expireAfterWrite(ttlMinutes, TimeUnit.MINUTES)
        .recordStats()
        .build();
  }

  public Optional<QueryResult> get(QueryCacheKey key) {
    try {
      QueryResult result = _cache.getIfPresent(key);
      if (result != null) {
        METRICS.recordCacheHit();
        return Optional.of(result);
      } else {
        METRICS.recordCacheMiss();
        return Optional.empty();
      }
    } catch (Exception e) {
      LOGGER.warn("Cache lookup failed", e);
      return Optional.empty();
    }
  }

  public void put(QueryCacheKey key, QueryResult result) {
    // Only cache successful queries
    if (result.isSuccess() && result.getNumRows() > 0) {
      // Don't cache overly large results
      if (estimateSize(result) < 10 * 1024 * 1024) {  // 10MB limit
        _cache.put(key, result);
      }
    }
  }

  private int estimateSize(QueryResult result) {
    // Rough estimate: rows * columns * avg_value_size
    return result.getNumRows() * result.getNumColumns() * 20;
  }
}
```

**Time-Based Invalidation:**

```java
// For queries on real-time data, use shorter TTL
public int getTTLMinutes(BrokerRequest request) {
  TimeRange range = extractTimeRange(request);

  if (range.getEnd() > System.currentTimeMillis() - 3600000) {
    return 1;  // Recent data (< 1 hour old): 1 min TTL
  } else if (range.getEnd() > System.currentTimeMillis() - 86400000) {
    return 5;  // Recent data (< 1 day old): 5 min TTL
  } else {
    return 60; // Historical data: 60 min TTL
  }
}
```

### 2. Segment-Level Cache

**Hot Segment Cache:**

```java
public class SegmentCache {
  // LRU cache of hot segments (fully loaded in memory)
  private final LoadingCache<String, ImmutableSegment> _cache;

  public SegmentCache(long maxMemoryBytes) {
    _cache = CacheBuilder.newBuilder()
        .maximumWeight(maxMemoryBytes)
        .weigher((String name, ImmutableSegment seg) -> seg.getSegmentSizeBytes())
        .expireAfterAccess(30, TimeUnit.MINUTES)
        .removalListener(this::onSegmentEvicted)
        .build(new CacheLoader<String, ImmutableSegment>() {
          @Override
          public ImmutableSegment load(String segmentName) throws Exception {
            return loadSegmentFromDisk(segmentName);
          }
        });
  }

  public ImmutableSegment getSegment(String segmentName) {
    try {
      ImmutableSegment segment = _cache.get(segmentName);
      METRICS.recordSegmentCacheHit();
      return segment;
    } catch (ExecutionException e) {
      METRICS.recordSegmentCacheMiss();
      throw new RuntimeException("Failed to load segment", e);
    }
  }

  private void onSegmentEvicted(RemovalNotification<String, ImmutableSegment> notification) {
    LOGGER.info("Evicting segment from cache: {} (cause: {})",
        notification.getKey(), notification.getCause());

    // Close segment and release resources
    try {
      notification.getValue().destroy();
    } catch (Exception e) {
      LOGGER.error("Failed to destroy evicted segment", e);
    }
  }
}
```

**Segment Pre-Warming:**

```java
public class SegmentWarmingService {
  private final ScheduledExecutorService _executor;
  private final SegmentCache _cache;

  public void warmFrequentSegments() {
    // Identify hot segments from query patterns
    List<String> hotSegments = identifyHotSegments();

    for (String segmentName : hotSegments) {
      _executor.submit(() -> {
        try {
          LOGGER.info("Pre-warming segment: {}", segmentName);
          _cache.getSegment(segmentName);  // Trigger load
        } catch (Exception e) {
          LOGGER.warn("Failed to pre-warm segment: {}", segmentName, e);
        }
      });
    }
  }

  private List<String> identifyHotSegments() {
    // Analyze query logs to find frequently accessed segments
    return _queryAnalyzer.getTopSegmentsByQueryCount(100);
  }

  public void scheduleWarming() {
    // Warm cache every hour
    _executor.scheduleAtFixedRate(
        this::warmFrequentSegments,
        0, 60, TimeUnit.MINUTES);
  }
}
```

### 3. Metadata Cache

**Schema and Config Cache:**

```java
public class MetadataCache {
  private final LoadingCache<String, Schema> _schemaCache;
  private final LoadingCache<String, TableConfig> _tableConfigCache;
  private final LoadingCache<String, RoutingTable> _routingTableCache;

  public MetadataCache() {
    _schemaCache = CacheBuilder.newBuilder()
        .maximumSize(1000)
        .expireAfterWrite(5, TimeUnit.MINUTES)
        .build(new CacheLoader<String, Schema>() {
          @Override
          public Schema load(String schemaName) {
            return fetchSchemaFromZK(schemaName);
          }
        });

    _tableConfigCache = CacheBuilder.newBuilder()
        .maximumSize(1000)
        .expireAfterWrite(5, TimeUnit.MINUTES)
        .build(new CacheLoader<String, TableConfig>() {
          @Override
          public TableConfig load(String tableName) {
            return fetchTableConfigFromZK(tableName);
          }
        });

    // Routing tables updated via Helix callback
    _routingTableCache = CacheBuilder.newBuilder()
        .maximumSize(1000)
        .build();
  }

  public Schema getSchema(String schemaName) {
    return _schemaCache.getUnchecked(schemaName);
  }

  public void invalidateSchema(String schemaName) {
    _schemaCache.invalidate(schemaName);
  }

  // ZK watcher for automatic invalidation
  public void setupZKWatcher() {
    _zkClient.subscribeDataChanges("/schemas", new IZkDataListener() {
      @Override
      public void handleDataChange(String dataPath, Object data) {
        String schemaName = extractSchemaName(dataPath);
        _schemaCache.invalidate(schemaName);
        LOGGER.info("Invalidated schema cache: {}", schemaName);
      }

      @Override
      public void handleDataDeleted(String dataPath) {
        String schemaName = extractSchemaName(dataPath);
        _schemaCache.invalidate(schemaName);
      }
    });
  }
}
```

### 4. Distributed Cache (Redis)

**For multi-broker deployments:**

```java
public class RedisQueryResultCache implements QueryResultCache {
  private final RedissonClient _client;
  private final RMapCache<QueryCacheKey, QueryResult> _cache;

  public RedisQueryResultCache(String redisUrl) {
    Config config = new Config();
    config.useSingleServer().setAddress(redisUrl);
    _client = Redisson.create(config);

    _cache = _client.getMapCache("pinot-query-results");
  }

  @Override
  public Optional<QueryResult> get(QueryCacheKey key) {
    QueryResult result = _cache.get(key);
    return Optional.ofNullable(result);
  }

  @Override
  public void put(QueryCacheKey key, QueryResult result, int ttlMinutes) {
    _cache.put(key, result, ttlMinutes, TimeUnit.MINUTES);
  }

  // Distributed eviction on table updates
  public void invalidateTableQueries(String tableName) {
    // Scan keys matching table (inefficient, but rare operation)
    _cache.keySet().stream()
        .filter(key -> key.referencesTable(tableName))
        .forEach(_cache::remove);
  }
}
```

### 5. Cache Invalidation Strategy

**Invalidation Triggers:**

1. **Time-based (TTL):** Default for most queries
2. **Table Update:** Segment upload/delete invalidates affected queries
3. **Schema Change:** Schema update invalidates all table queries
4. **Manual:** Admin API to clear specific caches

**Implementation:**

```java
public class CacheInvalidationService {

  public void onSegmentUpload(String tableName, String segmentName) {
    // Invalidate query results for this table's time range
    TimeRange segmentTimeRange = extractTimeRange(segmentName);
    _queryResultCache.invalidateTimeRange(tableName, segmentTimeRange);

    // Invalidate routing table
    _metadataCache.invalidateRoutingTable(tableName);

    LOGGER.info("Invalidated caches for table {} after segment upload",
        tableName);
  }

  public void onSchemaUpdate(String schemaName) {
    // Invalidate all queries for tables using this schema
    List<String> affectedTables = findTablesUsingSchema(schemaName);

    for (String tableName : affectedTables) {
      _queryResultCache.invalidateTable(tableName);
      _metadataCache.invalidateSchema(schemaName);
      _metadataCache.invalidateTableConfig(tableName);
    }

    LOGGER.info("Invalidated caches for schema {} affecting {} tables",
        schemaName, affectedTables.size());
  }
}
```

## Configuration

```properties
# Query result cache
pinot.broker.query.result.cache.enabled=true
pinot.broker.query.result.cache.max.size.mb=512
pinot.broker.query.result.cache.ttl.minutes=10
pinot.broker.query.result.cache.provider=local  # or redis

# Redis config (if provider=redis)
pinot.broker.query.result.cache.redis.url=redis://localhost:6379

# Segment cache
pinot.server.segment.cache.enabled=true
pinot.server.segment.cache.max.memory.gb=8
pinot.server.segment.cache.prewarming.enabled=true

# Metadata cache
pinot.broker.metadata.cache.enabled=true
pinot.broker.metadata.cache.ttl.minutes=5
```

## Implementation Plan

### Phase 1: Query Result Cache (4 weeks)
1. Implement cache key generation
2. Add local cache (Guava)
3. Integration with broker request handler
4. Metrics and monitoring
5. Configuration options

### Phase 2: Segment Cache (3 weeks)
1. Implement LRU segment cache
2. Eviction and resource management
3. Pre-warming service
4. Metrics

### Phase 3: Metadata Cache (2 weeks)
1. Schema/config caching
2. ZK watcher for invalidation
3. Routing table caching

### Phase 4: Distributed Cache (4 weeks)
1. Redis integration
2. Cache invalidation coordination
3. Multi-broker testing
4. Failover handling

### Phase 5: Optimization (3 weeks)
1. Cache hit rate analysis
2. TTL tuning
3. Eviction policy optimization
4. Compression for large results

**Total Duration:** ~16 weeks (4 months)

## Success Metrics

**Performance:**
- 50-90% latency reduction for cache hits
- 30-50% overall latency improvement
- Cache hit rate > 40% for production workloads

**Resource Usage:**
- Memory overhead < 20%
- Redis latency < 5ms (if used)

**Observability:**
```
pinot.cache.query.hit_rate
pinot.cache.query.size_bytes
pinot.cache.query.eviction_count
pinot.cache.segment.hit_rate
pinot.cache.metadata.hit_rate
```

## Backwards Compatibility

- All caching is optional (disabled by default)
- No query syntax changes
- Transparent to clients

## Alternatives Considered

1. **CDN/Reverse Proxy Caching:**
   - Pros: Offload from Pinot
   - Cons: Can't invalidate on data changes
   - Decision: Complement, not replace

2. **Materialized Views:**
   - Pros: Pre-computed aggregations
   - Cons: Complex to maintain, storage overhead
   - Decision: Separate feature, orthogonal

---
