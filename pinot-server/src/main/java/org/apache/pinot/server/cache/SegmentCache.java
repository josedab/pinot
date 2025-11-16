/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.pinot.server.cache;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.RemovalListener;
import com.google.common.cache.RemovalNotification;
import com.google.common.cache.Weigher;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.pinot.segment.spi.ImmutableSegment;
import org.apache.pinot.segment.spi.IndexSegment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * LRU cache for hot segments.
 * Keeps frequently accessed segments fully loaded in memory to avoid disk/network I/O.
 */
public class SegmentCache {
  private static final Logger LOGGER = LoggerFactory.getLogger(SegmentCache.class);

  private final Cache<String, ImmutableSegment> _cache;
  private final AtomicLong _hitCount = new AtomicLong(0);
  private final AtomicLong _missCount = new AtomicLong(0);
  private final AtomicLong _evictionCount = new AtomicLong(0);
  private final AtomicLong _totalMemoryBytes = new AtomicLong(0);
  private final SegmentLoader _segmentLoader;

  /**
   * Creates a segment cache.
   *
   * @param maxMemoryBytes Maximum memory for cached segments
   * @param expirationMinutes Expire segments after this many minutes of inactivity
   * @param segmentLoader Loader to fetch segments on cache miss
   */
  public SegmentCache(long maxMemoryBytes, int expirationMinutes, SegmentLoader segmentLoader) {
    _segmentLoader = segmentLoader;

    _cache = CacheBuilder.newBuilder()
        .maximumWeight(maxMemoryBytes)
        .weigher(new SegmentWeigher())
        .expireAfterAccess(expirationMinutes, TimeUnit.MINUTES)
        .removalListener(new SegmentRemovalListener())
        .recordStats()
        .build();

    LOGGER.info("Created SegmentCache with maxMemory={}MB, expiration={}min", maxMemoryBytes / (1024 * 1024),
        expirationMinutes);
  }

  /**
   * Gets a segment from cache, loading it if necessary.
   *
   * @param segmentName The segment name
   * @return The segment
   * @throws RuntimeException if segment cannot be loaded
   */
  public ImmutableSegment getSegment(String segmentName) {
    try {
      ImmutableSegment segment = _cache.getIfPresent(segmentName);
      if (segment != null) {
        _hitCount.incrementAndGet();
        LOGGER.debug("Segment cache hit: {}", segmentName);
        return segment;
      } else {
        _missCount.incrementAndGet();
        LOGGER.debug("Segment cache miss, loading: {}", segmentName);

        // Load segment
        segment = _segmentLoader.loadSegment(segmentName);
        if (segment != null) {
          _cache.put(segmentName, segment);
          _totalMemoryBytes.addAndGet(segment.getSegmentSizeBytes());
        }
        return segment;
      }
    } catch (Exception e) {
      LOGGER.error("Failed to load segment: {}", segmentName, e);
      throw new RuntimeException("Failed to load segment: " + segmentName, e);
    }
  }

  /**
   * Puts a segment in the cache.
   *
   * @param segmentName The segment name
   * @param segment The segment
   */
  public void putSegment(String segmentName, ImmutableSegment segment) {
    _cache.put(segmentName, segment);
    _totalMemoryBytes.addAndGet(segment.getSegmentSizeBytes());
    LOGGER.debug("Added segment to cache: {} (size: {} bytes)", segmentName, segment.getSegmentSizeBytes());
  }

  /**
   * Invalidates a cached segment.
   *
   * @param segmentName The segment name
   */
  public void invalidate(String segmentName) {
    _cache.invalidate(segmentName);
    LOGGER.info("Invalidated segment from cache: {}", segmentName);
  }

  /**
   * Clears all cached segments.
   */
  public void clear() {
    LOGGER.info("Clearing segment cache");
    _cache.invalidateAll();
    _totalMemoryBytes.set(0);
  }

  /**
   * Gets cache statistics.
   */
  public CacheStats getStats() {
    com.google.common.cache.CacheStats guavaStats = _cache.stats();
    return new CacheStats(_hitCount.get(), _missCount.get(), _evictionCount.get(), _cache.size(),
        _totalMemoryBytes.get());
  }

  /**
   * Closes the cache and releases resources.
   */
  public void close() {
    LOGGER.info("Closing SegmentCache");
    _cache.invalidateAll();
    _cache.cleanUp();
  }

  /**
   * Weigher for segments based on their memory footprint.
   */
  private static class SegmentWeigher implements Weigher<String, ImmutableSegment> {
    @Override
    public int weigh(String name, ImmutableSegment segment) {
      // Return size in bytes (Guava cache uses int, so cap at Integer.MAX_VALUE)
      long sizeBytes = segment.getSegmentSizeBytes();
      return (int) Math.min(sizeBytes, Integer.MAX_VALUE);
    }
  }

  /**
   * Removal listener to track evictions and clean up resources.
   */
  private class SegmentRemovalListener implements RemovalListener<String, ImmutableSegment> {
    @Override
    public void onRemoval(RemovalNotification<String, ImmutableSegment> notification) {
      _evictionCount.incrementAndGet();
      ImmutableSegment segment = notification.getValue();

      if (segment != null) {
        _totalMemoryBytes.addAndGet(-segment.getSegmentSizeBytes());
        LOGGER.info("Evicting segment from cache: {} (cause: {}, size: {} bytes)", notification.getKey(),
            notification.getCause(), segment.getSegmentSizeBytes());

        // Clean up segment resources
        try {
          segment.destroy();
        } catch (Exception e) {
          LOGGER.error("Failed to destroy evicted segment: {}", notification.getKey(), e);
        }
      }
    }
  }

  /**
   * Interface for loading segments on cache miss.
   */
  public interface SegmentLoader {
    /**
     * Loads a segment by name.
     *
     * @param segmentName The segment name
     * @return The loaded segment
     * @throws Exception if loading fails
     */
    ImmutableSegment loadSegment(String segmentName) throws Exception;
  }

  /**
   * Cache statistics holder.
   */
  public static class CacheStats {
    private final long _hitCount;
    private final long _missCount;
    private final long _evictionCount;
    private final long _size;
    private final long _memoryBytes;

    public CacheStats(long hitCount, long missCount, long evictionCount, long size, long memoryBytes) {
      _hitCount = hitCount;
      _missCount = missCount;
      _evictionCount = evictionCount;
      _size = size;
      _memoryBytes = memoryBytes;
    }

    public long getHitCount() {
      return _hitCount;
    }

    public long getMissCount() {
      return _missCount;
    }

    public long getEvictionCount() {
      return _evictionCount;
    }

    public long getSize() {
      return _size;
    }

    public long getMemoryBytes() {
      return _memoryBytes;
    }

    public double getHitRate() {
      long totalRequests = _hitCount + _missCount;
      return totalRequests == 0 ? 0.0 : (double) _hitCount / totalRequests;
    }

    @Override
    public String toString() {
      return "CacheStats{" + "hitCount=" + _hitCount + ", missCount=" + _missCount + ", hitRate="
          + String.format("%.2f%%", getHitRate() * 100) + ", evictionCount=" + _evictionCount + ", size=" + _size
          + ", memoryMB=" + (_memoryBytes / (1024 * 1024)) + '}';
    }
  }
}
