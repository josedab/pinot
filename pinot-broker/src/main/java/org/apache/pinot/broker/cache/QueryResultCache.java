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

import java.util.Optional;
import org.apache.pinot.common.response.broker.BrokerResponseNative;


/**
 * Interface for caching query results.
 * Implementations can be local (Guava cache) or distributed (Redis).
 */
public interface QueryResultCache {

  /**
   * Gets a cached query result.
   *
   * @param key The cache key
   * @return Optional containing the cached result, or empty if not found
   */
  Optional<BrokerResponseNative> get(QueryCacheKey key);

  /**
   * Puts a query result in the cache.
   *
   * @param key The cache key
   * @param result The query result to cache
   * @param ttlMinutes Time-to-live in minutes
   */
  void put(QueryCacheKey key, BrokerResponseNative result, int ttlMinutes);

  /**
   * Invalidates all cached results for a specific table.
   *
   * @param tableName The table name
   */
  void invalidateTable(String tableName);

  /**
   * Invalidates all cached results for a table within a time range.
   *
   * @param tableName The table name
   * @param startTime Start of time range (inclusive)
   * @param endTime End of time range (inclusive)
   */
  void invalidateTimeRange(String tableName, long startTime, long endTime);

  /**
   * Clears all cached results.
   */
  void clear();

  /**
   * Gets cache statistics.
   *
   * @return Cache statistics
   */
  CacheStats getStats();

  /**
   * Closes the cache and releases resources.
   */
  void close();

  /**
   * Cache statistics holder.
   */
  class CacheStats {
    private final long _hitCount;
    private final long _missCount;
    private final long _evictionCount;
    private final long _size;
    private final long _sizeBytes;

    public CacheStats(long hitCount, long missCount, long evictionCount, long size, long sizeBytes) {
      _hitCount = hitCount;
      _missCount = missCount;
      _evictionCount = evictionCount;
      _size = size;
      _sizeBytes = sizeBytes;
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

    public long getSizeBytes() {
      return _sizeBytes;
    }

    public double getHitRate() {
      long totalRequests = _hitCount + _missCount;
      return totalRequests == 0 ? 0.0 : (double) _hitCount / totalRequests;
    }

    @Override
    public String toString() {
      return "CacheStats{" + "hitCount=" + _hitCount + ", missCount=" + _missCount + ", hitRate="
          + String.format("%.2f%%", getHitRate() * 100) + ", evictionCount=" + _evictionCount + ", size=" + _size
          + ", sizeBytes=" + _sizeBytes + '}';
    }
  }
}
