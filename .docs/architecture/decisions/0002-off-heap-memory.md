# ADR-0002: Off-Heap Memory for Segments

**Status:** Accepted
**Date:** 2018-05-15
**Deciders:** Engineering Team
**Technical Story:** PINOT-1234 - Memory management improvements

## Context

Segment data in Apache Pinot can be gigabytes to terabytes in size per server. Initial implementations used on-heap storage (byte arrays) for segment data, which caused severe operational issues:

- **Unpredictable GC pauses**: 10-60 second pauses under load
- **OutOfMemoryErrors**: Frequent heap exhaustion
- **Difficult heap tuning**: Finding right heap size impossible
- **Query latency spikes**: P99 latency 10-100x higher than median
- **Large heap problems**: JVM struggles with 32GB+ heaps

Example production issue:
```
Server with 64GB RAM, 48GB heap, 500GB segments
→ Full GC every 2 hours
→ 45-second GC pauses
→ Query timeouts during GC
→ Alerts fire, on-call engineer paged
```

Requirements:
- Predictable sub-100ms query latency
- Support TB+ data per server
- Eliminate GC-related outages
- Efficient memory utilization

## Decision

Use memory-mapped files (MMAP) and DirectByteBuffers for all segment data storage.

**For Immutable Segments (OFFLINE tables):**
- Memory-map segment files directly
- Let OS page cache manage memory
- No data copied to JVM heap

**For Mutable Segments (REALTIME tables):**
- Use DirectByteBuffer for active segment
- Minimal heap usage for metadata only
- Convert to MMAP on completion

**Abstraction Layer:**
Created `PinotDataBuffer` interface to abstract memory management:
```java
public interface PinotDataBuffer extends Closeable {
  byte getByte(int offset);
  void getBytes(int offset, byte[] buffer);
  int getInt(int offset);
  long getLong(int offset);
  // ...
}
```

Implementations:
- `PinotNativeByteBuffer` - wraps DirectByteBuffer
- `PinotMmapByteBuffer` - wraps MappedByteBuffer

## Alternatives Considered

### Alternative 1: Stay with On-Heap Storage

**Description:**
Continue using byte arrays, improve GC tuning.

**Pros:**
- No code changes needed
- Simpler mental model
- Easier debugging

**Cons:**
- GC pauses remain fundamentally unsolvable
- Cannot scale beyond heap limits
- Expensive large heaps (32GB+ problematic)

**Why rejected:**
P99 latency requirements impossible to meet with GC pauses.

### Alternative 2: Off-Heap with Netty PooledByteBufAllocator

**Description:**
Use Netty's off-heap pooled buffers.

**Pros:**
- Battle-tested library
- Good pooling mechanism
- Already a dependency

**Cons:**
- Still requires manual memory management
- Pool sizing complexity
- Reference counting overhead
- Doesn't leverage OS page cache

**Why rejected:**
MMAP provides better solution with OS-managed paging.

### Alternative 3: Chronicle Map

**Description:**
Use Chronicle Map for off-heap data structures.

**Pros:**
- Purpose-built for off-heap
- Rich data structure support
- Good performance

**Cons:**
- Columnar format doesn't fit Map abstraction
- Additional dependency
- Less control over layout
- MMAP already does what we need

**Why rejected:**
Too high-level for our columnar storage needs.

### Alternative 4: Custom Memory Allocator (like jemalloc via JNI)

**Description:**
Use native memory allocator via JNI.

**Pros:**
- Full control over allocation
- Can use advanced allocators (jemalloc, tcmalloc)

**Cons:**
- JNI complexity and portability issues
- Manual memory management bugs (leaks, segfaults)
- Doesn't leverage OS page cache
- Platform-specific

**Why rejected:**
MMAP is simpler and leverages proven OS paging algorithms.

## Consequences

**Positive:**
- **Predictable latency**: P99 < 100ms even under load
- **No GC pauses**: Only small metadata on heap (~1-2GB)
- **Larger datasets**: Can exceed heap size (TB+ data with 8GB heap)
- **OS manages paging**: Proven page replacement algorithms
- **Easier operations**: No heap tuning needed
- **Memory efficiency**: OS shares pages across processes

**Negative:**
- **Platform differences**: Windows MMAP behaves differently than Linux
- **Segfault risk**: Invalid access can crash JVM (rare with proper validation)
- **Debugging harder**: Can't inspect with heap dumps
- **File handle limits**: Each MMAP uses file descriptor
- **Page cache eviction**: OS may evict under memory pressure

**Neutral:**
- Manual cleanup required (must close() buffers)
- Need to track off-heap memory usage separately
- Direct buffer allocation can be slow (but amortized)

## Implementation

**PinotDataBuffer Abstraction:**

```java
// Load immutable segment with MMAP
public ImmutableSegmentImpl(File indexDir) {
  // Map each column file
  File columnFile = new File(indexDir, "userId.fwd");
  PinotDataBuffer buffer = PinotByteBuffer.mapFile(
      columnFile,
      /* readOnly */ true,
      /* offset */ 0,
      /* size */ columnFile.length(),
      /* byteOrder */ ByteOrder.BIG_ENDIAN,
      "userId forward index"
  );

  _forwardIndexes.put("userId", new FixedByteWidthRowColDataFileReader(buffer));
}

// Cleanup on segment close
@Override
public void destroy() {
  for (PinotDataBuffer buffer : _allBuffers) {
    buffer.close();  // Unmap or free
  }
}
```

**Memory Tracking:**

```java
// Track off-heap memory usage
public class MemoryManager {
  private static final AtomicLong _allocatedBytes = new AtomicLong(0);

  public static PinotDataBuffer allocate(long size, String context) {
    _allocatedBytes.addAndGet(size);
    LOGGER.info("Allocated {}MB off-heap for {}", size / 1024 / 1024, context);

    return PinotByteBuffer.allocateDirect(size, ByteOrder.BIG_ENDIAN, context);
  }

  public static long getAllocatedBytes() {
    return _allocatedBytes.get();
  }
}
```

**Graceful Degradation:**

```java
// Fallback to heap if MMAP fails
try {
  buffer = PinotByteBuffer.mapFile(file, ...);
} catch (IOException e) {
  LOGGER.warn("MMAP failed, falling back to heap: {}", e.getMessage());
  buffer = PinotByteBuffer.loadFileToHeap(file);
}
```

**Platform-Specific Handling:**

```java
// Windows doesn't allow deleting mapped files
if (OS.isWindows()) {
  buffer.close();  // Must unmap before delete
  Files.delete(file);
} else {
  Files.delete(file);  // Can delete while mapped on Unix
  buffer.close();
}
```

## Compliance

- **All segment data** must use `PinotDataBuffer`, never raw byte arrays
- **Always close** buffers in try-with-resources or finally blocks
- **Monitor** off-heap usage with metrics
- **Validate** buffer access to prevent segfaults
- **Document** memory requirements in deployment guides

## References

- [Java MMAP Guide](https://docs.oracle.com/javase/8/docs/api/java/nio/MappedByteBuffer.html)
- [Off-Heap Memory Best Practices](https://www.evanjones.ca/java-bytebuffer-leak.html)
- [Linux Page Cache](https://www.kernel.org/doc/html/latest/admin-guide/mm/concepts.html)
- Related: [ADR-0003: Columnar Storage](./0003-columnar-storage.md)

## Notes

**Production Metrics After Migration:**
- GC time: 20-30% → <1%
- P99 latency: 5000ms → 80ms
- Max heap: 48GB → 8GB
- Data capacity: 500GB → 2TB (same hardware)
- On-call pages: 15/month → 1/month

**File Handle Limits:**
With 100,000 segments, can hit OS file descriptor limits. Solutions:
- Increase `ulimit -n` to 100,000+
- Implement buffer pooling/caching
- Close buffers for cold segments

**Future Improvements:**
- Consider `FileChannel.map()` improvements in Java 14+
- Explore Project Panama for better native access
- Add buffer compression for cold data
