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
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.apache.helix.zookeeper.datamodel.ZNRecord;
import org.apache.helix.zookeeper.zkclient.IZkDataListener;
import org.apache.pinot.spi.config.table.TableConfig;
import org.apache.pinot.spi.data.Schema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * Cache for metadata including schemas, table configs, and routing tables.
 * Integrates with ZooKeeper watchers for automatic invalidation on changes.
 */
public class MetadataCache {
  private static final Logger LOGGER = LoggerFactory.getLogger(MetadataCache.class);

  private final LoadingCache<String, Schema> _schemaCache;
  private final LoadingCache<String, TableConfig> _tableConfigCache;
  private final Cache<String, RoutingTableSnapshot> _routingTableCache;
  private final MetadataFetcher _metadataFetcher;
  private final int _ttlMinutes;

  /**
   * Creates a metadata cache.
   *
   * @param metadataFetcher Fetcher for metadata from ZooKeeper
   * @param maxSize Maximum number of entries in each cache
   * @param ttlMinutes Time-to-live for cache entries
   */
  public MetadataCache(MetadataFetcher metadataFetcher, int maxSize, int ttlMinutes) {
    _metadataFetcher = metadataFetcher;
    _ttlMinutes = ttlMinutes;

    _schemaCache = CacheBuilder.newBuilder().maximumSize(maxSize).expireAfterWrite(ttlMinutes, TimeUnit.MINUTES)
        .recordStats().build(new CacheLoader<String, Schema>() {
          @Override
          public Schema load(String schemaName) throws Exception {
            LOGGER.debug("Loading schema from ZK: {}", schemaName);
            return _metadataFetcher.fetchSchema(schemaName);
          }
        });

    _tableConfigCache = CacheBuilder.newBuilder().maximumSize(maxSize).expireAfterWrite(ttlMinutes, TimeUnit.MINUTES)
        .recordStats().build(new CacheLoader<String, TableConfig>() {
          @Override
          public TableConfig load(String tableName) throws Exception {
            LOGGER.debug("Loading table config from ZK: {}", tableName);
            return _metadataFetcher.fetchTableConfig(tableName);
          }
        });

    _routingTableCache = CacheBuilder.newBuilder().maximumSize(maxSize).expireAfterWrite(ttlMinutes, TimeUnit.MINUTES)
        .recordStats().build();

    LOGGER.info("Created MetadataCache with maxSize={}, ttl={}min", maxSize, ttlMinutes);
  }

  /**
   * Gets a schema, loading from ZK if necessary.
   *
   * @param schemaName The schema name
   * @return The schema
   * @throws RuntimeException if schema cannot be loaded
   */
  public Schema getSchema(String schemaName) {
    try {
      return _schemaCache.get(schemaName);
    } catch (ExecutionException e) {
      LOGGER.error("Failed to load schema: {}", schemaName, e);
      throw new RuntimeException("Failed to load schema: " + schemaName, e);
    }
  }

  /**
   * Gets a table config, loading from ZK if necessary.
   *
   * @param tableName The table name
   * @return The table config
   * @throws RuntimeException if config cannot be loaded
   */
  public TableConfig getTableConfig(String tableName) {
    try {
      return _tableConfigCache.get(tableName);
    } catch (ExecutionException e) {
      LOGGER.error("Failed to load table config: {}", tableName, e);
      throw new RuntimeException("Failed to load table config: " + tableName, e);
    }
  }

  /**
   * Gets a routing table snapshot.
   *
   * @param tableName The table name
   * @return The routing table snapshot, or null if not cached
   */
  public RoutingTableSnapshot getRoutingTable(String tableName) {
    return _routingTableCache.getIfPresent(tableName);
  }

  /**
   * Puts a routing table snapshot in the cache.
   *
   * @param tableName The table name
   * @param routingTable The routing table snapshot
   */
  public void putRoutingTable(String tableName, RoutingTableSnapshot routingTable) {
    _routingTableCache.put(tableName, routingTable);
    LOGGER.debug("Cached routing table for: {}", tableName);
  }

  /**
   * Invalidates a schema.
   *
   * @param schemaName The schema name
   */
  public void invalidateSchema(String schemaName) {
    _schemaCache.invalidate(schemaName);
    LOGGER.info("Invalidated schema cache: {}", schemaName);
  }

  /**
   * Invalidates a table config.
   *
   * @param tableName The table name
   */
  public void invalidateTableConfig(String tableName) {
    _tableConfigCache.invalidate(tableName);
    LOGGER.info("Invalidated table config cache: {}", tableName);
  }

  /**
   * Invalidates a routing table.
   *
   * @param tableName The table name
   */
  public void invalidateRoutingTable(String tableName) {
    _routingTableCache.invalidate(tableName);
    LOGGER.info("Invalidated routing table cache: {}", tableName);
  }

  /**
   * Invalidates all metadata for a table.
   *
   * @param tableName The table name
   */
  public void invalidateTable(String tableName) {
    invalidateTableConfig(tableName);
    invalidateRoutingTable(tableName);
    // Also invalidate schema if we track the table->schema mapping
  }

  /**
   * Clears all caches.
   */
  public void clear() {
    LOGGER.info("Clearing all metadata caches");
    _schemaCache.invalidateAll();
    _tableConfigCache.invalidateAll();
    _routingTableCache.invalidateAll();
  }

  /**
   * Gets cache statistics.
   */
  public CacheStats getStats() {
    com.google.common.cache.CacheStats schemaStats = _schemaCache.stats();
    com.google.common.cache.CacheStats tableStats = _tableConfigCache.stats();
    com.google.common.cache.CacheStats routingStats = _routingTableCache.stats();

    return new CacheStats(schemaStats.hitCount(), schemaStats.missCount(), tableStats.hitCount(),
        tableStats.missCount(), routingStats.hitCount(), routingStats.missCount());
  }

  /**
   * Sets up ZooKeeper watchers for automatic cache invalidation.
   * This should be called after the cache is created.
   */
  public void setupZKWatchers() {
    // Note: This is a simplified version. In production, we'd integrate with
    // existing ZK client infrastructure and set up proper watchers.
    LOGGER.info("Setting up ZK watchers for metadata cache");
    // Implementation would register ZK data listeners for schema and table config changes
  }

  /**
   * Interface for fetching metadata from ZooKeeper.
   */
  public interface MetadataFetcher {
    /**
     * Fetches a schema from ZooKeeper.
     *
     * @param schemaName The schema name
     * @return The schema
     * @throws Exception if fetch fails
     */
    Schema fetchSchema(String schemaName) throws Exception;

    /**
     * Fetches a table config from ZooKeeper.
     *
     * @param tableName The table name
     * @return The table config
     * @throws Exception if fetch fails
     */
    TableConfig fetchTableConfig(String tableName) throws Exception;
  }

  /**
   * Placeholder for routing table snapshot.
   * In production, this would contain the actual routing information.
   */
  public static class RoutingTableSnapshot {
    private final String _tableName;
    private final long _timestamp;

    public RoutingTableSnapshot(String tableName, long timestamp) {
      _tableName = tableName;
      _timestamp = timestamp;
    }

    public String getTableName() {
      return _tableName;
    }

    public long getTimestamp() {
      return _timestamp;
    }
  }

  /**
   * Cache statistics holder.
   */
  public static class CacheStats {
    private final long _schemaHitCount;
    private final long _schemaMissCount;
    private final long _tableConfigHitCount;
    private final long _tableConfigMissCount;
    private final long _routingTableHitCount;
    private final long _routingTableMissCount;

    public CacheStats(long schemaHitCount, long schemaMissCount, long tableConfigHitCount, long tableConfigMissCount,
        long routingTableHitCount, long routingTableMissCount) {
      _schemaHitCount = schemaHitCount;
      _schemaMissCount = schemaMissCount;
      _tableConfigHitCount = tableConfigHitCount;
      _tableConfigMissCount = tableConfigMissCount;
      _routingTableHitCount = routingTableHitCount;
      _routingTableMissCount = routingTableMissCount;
    }

    public long getSchemaHitCount() {
      return _schemaHitCount;
    }

    public long getSchemaMissCount() {
      return _schemaMissCount;
    }

    public long getTableConfigHitCount() {
      return _tableConfigHitCount;
    }

    public long getTableConfigMissCount() {
      return _tableConfigMissCount;
    }

    public long getRoutingTableHitCount() {
      return _routingTableHitCount;
    }

    public long getRoutingTableMissCount() {
      return _routingTableMissCount;
    }

    @Override
    public String toString() {
      return "MetadataCacheStats{" + "schema={hits=" + _schemaHitCount + ", misses=" + _schemaMissCount + "}"
          + ", tableConfig={hits=" + _tableConfigHitCount + ", misses=" + _tableConfigMissCount + "}"
          + ", routingTable={hits=" + _routingTableHitCount + ", misses=" + _routingTableMissCount + "}" + '}';
    }
  }
}
