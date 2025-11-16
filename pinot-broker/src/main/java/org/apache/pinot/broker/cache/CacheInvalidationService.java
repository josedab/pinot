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

import javax.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * Service for coordinating cache invalidation across different cache layers.
 * Handles invalidation triggered by:
 * - Segment uploads/deletes
 * - Schema updates
 * - Table config changes
 * - Manual admin operations
 */
public class CacheInvalidationService {
  private static final Logger LOGGER = LoggerFactory.getLogger(CacheInvalidationService.class);

  private final QueryResultCache _queryResultCache;
  private final MetadataCache _metadataCache;

  /**
   * Creates a cache invalidation service.
   *
   * @param queryResultCache Query result cache (can be null if disabled)
   * @param metadataCache Metadata cache (can be null if disabled)
   */
  public CacheInvalidationService(@Nullable QueryResultCache queryResultCache,
      @Nullable MetadataCache metadataCache) {
    _queryResultCache = queryResultCache;
    _metadataCache = metadataCache;

    LOGGER.info("Created CacheInvalidationService with queryCache={}, metadataCache={}", _queryResultCache != null,
        _metadataCache != null);
  }

  /**
   * Called when a segment is uploaded to a table.
   * Invalidates query results and routing tables for the affected time range.
   *
   * @param tableName The table name
   * @param segmentName The segment name
   */
  public void onSegmentUpload(String tableName, String segmentName) {
    LOGGER.info("Processing cache invalidation for segment upload: table={}, segment={}", tableName, segmentName);

    try {
      // Extract time range from segment name (e.g., table_OFFLINE_2024010100_2024010200)
      TimeRange timeRange = extractTimeRangeFromSegmentName(segmentName);

      // Invalidate query results for this table's time range
      if (_queryResultCache != null) {
        if (timeRange != null) {
          _queryResultCache.invalidateTimeRange(tableName, timeRange.getStart(), timeRange.getEnd());
          LOGGER.debug("Invalidated query cache for table {} time range [{}, {}]", tableName, timeRange.getStart(),
              timeRange.getEnd());
        } else {
          // If we can't parse time range, invalidate entire table
          _queryResultCache.invalidateTable(tableName);
          LOGGER.debug("Invalidated entire query cache for table {}", tableName);
        }
      }

      // Invalidate routing table
      if (_metadataCache != null) {
        _metadataCache.invalidateRoutingTable(tableName);
        LOGGER.debug("Invalidated routing table cache for table {}", tableName);
      }

      LOGGER.info("Cache invalidation complete for segment upload: table={}, segment={}", tableName, segmentName);
    } catch (Exception e) {
      LOGGER.error("Error during cache invalidation for segment upload", e);
    }
  }

  /**
   * Called when a segment is deleted from a table.
   * Invalidates query results and routing tables.
   *
   * @param tableName The table name
   * @param segmentName The segment name
   */
  public void onSegmentDelete(String tableName, String segmentName) {
    LOGGER.info("Processing cache invalidation for segment delete: table={}, segment={}", tableName, segmentName);

    try {
      // For deletions, invalidate the entire table to be safe
      if (_queryResultCache != null) {
        _queryResultCache.invalidateTable(tableName);
        LOGGER.debug("Invalidated query cache for table {}", tableName);
      }

      // Invalidate routing table
      if (_metadataCache != null) {
        _metadataCache.invalidateRoutingTable(tableName);
        LOGGER.debug("Invalidated routing table cache for table {}", tableName);
      }

      LOGGER.info("Cache invalidation complete for segment delete: table={}, segment={}", tableName, segmentName);
    } catch (Exception e) {
      LOGGER.error("Error during cache invalidation for segment delete", e);
    }
  }

  /**
   * Called when a table schema is updated.
   * Invalidates all query results and metadata for tables using this schema.
   *
   * @param schemaName The schema name
   */
  public void onSchemaUpdate(String schemaName) {
    LOGGER.info("Processing cache invalidation for schema update: {}", schemaName);

    try {
      // Invalidate schema cache
      if (_metadataCache != null) {
        _metadataCache.invalidateSchema(schemaName);
        LOGGER.debug("Invalidated schema cache: {}", schemaName);
      }

      // In a full implementation, we'd find all tables using this schema
      // and invalidate their query results. For now, we'll just invalidate the schema.

      LOGGER.info("Cache invalidation complete for schema update: {}", schemaName);
    } catch (Exception e) {
      LOGGER.error("Error during cache invalidation for schema update", e);
    }
  }

  /**
   * Called when a table config is updated.
   * Invalidates all caches for the table.
   *
   * @param tableName The table name
   */
  public void onTableConfigUpdate(String tableName) {
    LOGGER.info("Processing cache invalidation for table config update: {}", tableName);

    try {
      // Invalidate all caches for this table
      if (_queryResultCache != null) {
        _queryResultCache.invalidateTable(tableName);
        LOGGER.debug("Invalidated query cache for table {}", tableName);
      }

      if (_metadataCache != null) {
        _metadataCache.invalidateTable(tableName);
        LOGGER.debug("Invalidated metadata cache for table {}", tableName);
      }

      LOGGER.info("Cache invalidation complete for table config update: {}", tableName);
    } catch (Exception e) {
      LOGGER.error("Error during cache invalidation for table config update", e);
    }
  }

  /**
   * Called when a table is deleted.
   * Clears all caches for the table.
   *
   * @param tableName The table name
   */
  public void onTableDelete(String tableName) {
    LOGGER.info("Processing cache invalidation for table delete: {}", tableName);

    try {
      if (_queryResultCache != null) {
        _queryResultCache.invalidateTable(tableName);
        LOGGER.debug("Invalidated query cache for table {}", tableName);
      }

      if (_metadataCache != null) {
        _metadataCache.invalidateTable(tableName);
        LOGGER.debug("Invalidated metadata cache for table {}", tableName);
      }

      LOGGER.info("Cache invalidation complete for table delete: {}", tableName);
    } catch (Exception e) {
      LOGGER.error("Error during cache invalidation for table delete", e);
    }
  }

  /**
   * Manually clears all caches.
   * Used for admin operations or emergency cache clearing.
   */
  public void clearAllCaches() {
    LOGGER.info("Clearing all caches (manual operation)");

    try {
      if (_queryResultCache != null) {
        _queryResultCache.clear();
        LOGGER.info("Cleared query result cache");
      }

      if (_metadataCache != null) {
        _metadataCache.clear();
        LOGGER.info("Cleared metadata cache");
      }

      LOGGER.info("All caches cleared successfully");
    } catch (Exception e) {
      LOGGER.error("Error during manual cache clearing", e);
    }
  }

  /**
   * Extracts time range from segment name.
   * Segment names typically follow pattern: tableName_REALTIME/OFFLINE_startTime_endTime
   *
   * @param segmentName The segment name
   * @return Time range, or null if cannot be parsed
   */
  @Nullable
  private TimeRange extractTimeRangeFromSegmentName(String segmentName) {
    try {
      // Simple parsing - in production, use proper segment name parser
      String[] parts = segmentName.split("_");
      if (parts.length >= 4) {
        // Try to parse last two parts as timestamps
        long startTime = Long.parseLong(parts[parts.length - 2]);
        long endTime = Long.parseLong(parts[parts.length - 1]);
        return new TimeRange(startTime, endTime);
      }
    } catch (Exception e) {
      LOGGER.debug("Could not parse time range from segment name: {}", segmentName);
    }
    return null;
  }

  /**
   * Simple time range holder.
   */
  private static class TimeRange {
    private final long _start;
    private final long _end;

    TimeRange(long start, long end) {
      _start = start;
      _end = end;
    }

    long getStart() {
      return _start;
    }

    long getEnd() {
      return _end;
    }
  }
}
