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
package org.apache.pinot.broker.cache;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.RemovalListener;
import com.google.common.cache.RemovalNotification;
import com.google.common.cache.Weigher;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.pinot.common.response.broker.BrokerResponseNative;
import org.apache.pinot.common.response.broker.ResultTable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * Local (in-memory) implementation of QueryResultCache using Guava Cache.
 * This cache is local to each broker instance and uses an LRU eviction policy.
 */
public class LocalQueryResultCache implements QueryResultCache {
  private static final Logger LOGGER = LoggerFactory.getLogger(LocalQueryResultCache.class);

  private final Cache<QueryCacheKey, CachedResult> _cache;
  private final AtomicLong _hitCount = new AtomicLong(0);
  private final AtomicLong _missCount = new AtomicLong(0);
  private final AtomicLong _evictionCount = new AtomicLong(0);
  private final AtomicLong _totalSizeBytes = new AtomicLong(0);
  private final int _maxResultSizeBytes;

  /**
   * Creates a local query result cache.
   *
   * @param maxSizeMB Maximum cache size in megabytes
   * @param defaultTtlMinutes Default TTL in minutes
   * @param maxResultSizeMB Maximum individual result size to cache (in MB)
   */
  public LocalQueryResultCache(int maxSizeMB, int defaultTtlMinutes, int maxResultSizeMB) {
    _maxResultSizeBytes = maxResultSizeMB * 1024 * 1024;

    _cache = CacheBuilder.newBuilder()
        .maximumWeight(maxSizeMB * 1024L * 1024L)  // Convert MB to bytes
        .weigher(new ResultWeigher())
        .expireAfterWrite(defaultTtlMinutes, TimeUnit.MINUTES)
        .removalListener(new ResultRemovalListener())
        .recordStats()
        .build();

    LOGGER.info("Created LocalQueryResultCache with maxSize={}MB, defaultTTL={}min, maxResultSize={}MB", maxSizeMB,
        defaultTtlMinutes, maxResultSizeMB);
  }

  @Override
  public Optional<BrokerResponseNative> get(QueryCacheKey key) {
    try {
      CachedResult cached = _cache.getIfPresent(key);
      if (cached != null && !cached.isExpired()) {
        _hitCount.incrementAndGet();
        LOGGER.debug("Cache hit for key: {}", key);
        return Optional.of(cached.getResult());
      } else {
        _missCount.incrementAndGet();
        if (cached != null && cached.isExpired()) {
          _cache.invalidate(key);
          LOGGER.debug("Cache entry expired for key: {}", key);
        } else {
          LOGGER.debug("Cache miss for key: {}", key);
        }
        return Optional.empty();
      }
    } catch (Exception e) {
      LOGGER.warn("Error retrieving from cache", e);
      _missCount.incrementAndGet();
      return Optional.empty();
    }
  }

  @Override
  public void put(QueryCacheKey key, BrokerResponseNative result, int ttlMinutes) {
    // Only cache successful queries with results
    if (result.getExceptionsSize() > 0 || result.getNumRowsResultSet() == 0) {
      LOGGER.debug("Not caching result with exceptions or no rows");
      return;
    }

    // Estimate size and check if result is too large
    int estimatedSize = estimateResultSize(result);
    if (estimatedSize > _maxResultSizeBytes) {
      LOGGER.debug("Result too large to cache: {} bytes (max: {} bytes)", estimatedSize, _maxResultSizeBytes);
      return;
    }

    try {
      long expirationTime = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(ttlMinutes);
      CachedResult cachedResult = new CachedResult(result, estimatedSize, expirationTime);
      _cache.put(key, cachedResult);
      _totalSizeBytes.addAndGet(estimatedSize);
      LOGGER.debug("Cached result for key: {} (size: {} bytes, TTL: {} min)", key, estimatedSize, ttlMinutes);
    } catch (Exception e) {
      LOGGER.warn("Error putting into cache", e);
    }
  }

  @Override
  public void invalidateTable(String tableName) {
    LOGGER.info("Invalidating cache entries for table: {}", tableName);
    // Simple implementation: clear entire cache
    // In production, we'd iterate and selectively invalidate
    long sizeBefore = _cache.size();
    _cache.invalidateAll();
    _totalSizeBytes.set(0);
    LOGGER.info("Invalidated {} cache entries for table: {}", sizeBefore, tableName);
  }

  @Override
  public void invalidateTimeRange(String tableName, long startTime, long endTime) {
    LOGGER.info("Invalidating cache entries for table: {} in time range [{}, {}]", tableName, startTime, endTime);
    // Simplified: invalidate entire table
    // In production, we'd check time windows in keys
    invalidateTable(tableName);
  }

  @Override
  public void clear() {
    LOGGER.info("Clearing entire query result cache");
    _cache.invalidateAll();
    _totalSizeBytes.set(0);
    _hitCount.set(0);
    _missCount.set(0);
    _evictionCount.set(0);
  }

  @Override
  public CacheStats getStats() {
    com.google.common.cache.CacheStats guavaStats = _cache.stats();
    return new CacheStats(_hitCount.get(), _missCount.get(), _evictionCount.get(), _cache.size(),
        _totalSizeBytes.get());
  }

  @Override
  public void close() {
    LOGGER.info("Closing LocalQueryResultCache");
    _cache.invalidateAll();
    _cache.cleanUp();
  }

  /**
   * Estimates the size of a broker response in bytes.
   */
  private int estimateResultSize(BrokerResponseNative result) {
    int size = 0;

    // Result table
    ResultTable resultTable = result.getResultTable();
    if (resultTable != null) {
      int numRows = resultTable.getRows().size();
      int numColumns = resultTable.getDataSchema() != null ? resultTable.getDataSchema().size() : 0;

      // Rough estimate: each cell is ~20 bytes on average (varies by data type)
      size += numRows * numColumns * 20;

      // Column names
      if (resultTable.getDataSchema() != null) {
        for (int i = 0; i < resultTable.getDataSchema().size(); i++) {
          String columnName = resultTable.getDataSchema().getColumnName(i);
          size += columnName != null ? columnName.length() * 2 : 0;  // 2 bytes per char
        }
      }
    }

    // Metadata overhead
    size += 1024;  // Rough estimate for metadata

    return size;
  }

  /**
   * Weigher for cache entries based on estimated result size.
   */
  private static class ResultWeigher implements Weigher<QueryCacheKey, CachedResult> {
    @Override
    public int weigh(QueryCacheKey key, CachedResult value) {
      return value.getSizeBytes();
    }
  }

  /**
   * Removal listener to track evictions.
   */
  private class ResultRemovalListener implements RemovalListener<QueryCacheKey, CachedResult> {
    @Override
    public void onRemoval(RemovalNotification<QueryCacheKey, CachedResult> notification) {
      _evictionCount.incrementAndGet();
      CachedResult result = notification.getValue();
      if (result != null) {
        _totalSizeBytes.addAndGet(-result.getSizeBytes());
      }
      LOGGER.debug("Evicted cache entry: {} (cause: {})", notification.getKey(), notification.getCause());
    }
  }

  /**
   * Wrapper for cached results with expiration time.
   */
  private static class CachedResult {
    private final BrokerResponseNative _result;
    private final int _sizeBytes;
    private final long _expirationTime;

    CachedResult(BrokerResponseNative result, int sizeBytes, long expirationTime) {
      _result = result;
      _sizeBytes = sizeBytes;
      _expirationTime = expirationTime;
    }

    BrokerResponseNative getResult() {
      return _result;
    }

    int getSizeBytes() {
      return _sizeBytes;
    }

    boolean isExpired() {
      return System.currentTimeMillis() > _expirationTime;
    }
  }
}
