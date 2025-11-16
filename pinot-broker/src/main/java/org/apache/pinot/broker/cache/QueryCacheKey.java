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

import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import javax.annotation.Nullable;
import org.apache.pinot.common.request.BrokerRequest;
import org.apache.pinot.common.request.Expression;
import org.apache.pinot.common.request.PinotQuery;
import org.apache.pinot.spi.utils.TimestampIndexUtils;


/**
 * Cache key for query result caching. The key includes:
 * - Normalized SQL query string
 * - Time window (aligned to configurable boundaries)
 * - Query options that affect results
 */
public class QueryCacheKey {
  private final String _normalizedSql;
  private final long _timeWindowStart;
  private final long _timeWindowEnd;
  private final Map<String, String> _queryOptions;
  private final int _hashCode;

  private QueryCacheKey(String normalizedSql, long timeWindowStart, long timeWindowEnd,
      Map<String, String> queryOptions) {
    _normalizedSql = normalizedSql;
    _timeWindowStart = timeWindowStart;
    _timeWindowEnd = timeWindowEnd;
    _queryOptions = queryOptions != null ? new TreeMap<>(queryOptions) : new TreeMap<>();
    _hashCode = Objects.hash(_normalizedSql, _timeWindowStart, _timeWindowEnd, _queryOptions);
  }

  /**
   * Creates a cache key from a broker request.
   * @param request The broker request
   * @param timeWindowGranularityMs Time window granularity in milliseconds (for alignment)
   * @return A QueryCacheKey instance
   */
  public static QueryCacheKey create(BrokerRequest request, long timeWindowGranularityMs) {
    PinotQuery pinotQuery = request.getPinotQuery();

    // Normalize SQL - use the query string directly for now
    // In production, we'd normalize whitespace, case, predicate order, etc.
    String normalizedSql = normalizeSql(pinotQuery);

    // Extract time range from filter expressions
    TimeRange timeRange = extractTimeRange(pinotQuery);

    // Align time windows to boundaries
    long windowStart = alignToTimeWindow(timeRange.getStart(), timeWindowGranularityMs);
    long windowEnd = alignToTimeWindow(timeRange.getEnd(), timeWindowGranularityMs);

    // Include relevant query options
    Map<String, String> queryOptions = request.getPinotQuery().getQueryOptions();

    return new QueryCacheKey(normalizedSql, windowStart, windowEnd, queryOptions);
  }

  /**
   * Normalizes SQL query for consistent cache key generation.
   * Current implementation uses the query string as-is.
   * Future improvements: lowercase, whitespace normalization, predicate sorting.
   */
  private static String normalizeSql(PinotQuery pinotQuery) {
    // For now, use a simple approach - serialize the query structure
    StringBuilder sb = new StringBuilder();

    // Table name
    sb.append("FROM:").append(pinotQuery.getDataSource().getTableName()).append(";");

    // Select list
    sb.append("SELECT:");
    if (pinotQuery.getSelectList() != null) {
      for (Expression expr : pinotQuery.getSelectList()) {
        sb.append(expr.toString()).append(",");
      }
    }
    sb.append(";");

    // Filter
    if (pinotQuery.getFilterExpression() != null) {
      sb.append("WHERE:").append(pinotQuery.getFilterExpression().toString()).append(";");
    }

    // Group by
    if (pinotQuery.getGroupByList() != null && !pinotQuery.getGroupByList().isEmpty()) {
      sb.append("GROUPBY:");
      for (Expression expr : pinotQuery.getGroupByList()) {
        sb.append(expr.toString()).append(",");
      }
      sb.append(";");
    }

    // Order by
    if (pinotQuery.getOrderByList() != null && !pinotQuery.getOrderByList().isEmpty()) {
      sb.append("ORDERBY:").append(pinotQuery.getOrderByList().toString()).append(";");
    }

    // Limit
    sb.append("LIMIT:").append(pinotQuery.getLimit()).append(";");

    return sb.toString();
  }

  /**
   * Extracts time range from query filters.
   * This is a simplified implementation - in production, we'd parse filter expressions
   * to find time column predicates.
   */
  private static TimeRange extractTimeRange(PinotQuery pinotQuery) {
    // Default to current time if no time filter found
    long currentTime = System.currentTimeMillis();

    // In a full implementation, we would:
    // 1. Identify the time column from table config
    // 2. Parse filter expressions to find time predicates
    // 3. Extract min/max time bounds
    // For now, return a default range
    return new TimeRange(currentTime - 3600000, currentTime); // Last hour
  }

  /**
   * Aligns timestamp to time window boundaries.
   * This improves cache hit rate by grouping queries with similar time ranges.
   */
  private static long alignToTimeWindow(long timestamp, long granularityMs) {
    if (granularityMs <= 0) {
      return timestamp;
    }
    return (timestamp / granularityMs) * granularityMs;
  }

  public String getNormalizedSql() {
    return _normalizedSql;
  }

  public long getTimeWindowStart() {
    return _timeWindowStart;
  }

  public long getTimeWindowEnd() {
    return _timeWindowEnd;
  }

  public Map<String, String> getQueryOptions() {
    return _queryOptions;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    QueryCacheKey that = (QueryCacheKey) o;
    return _timeWindowStart == that._timeWindowStart && _timeWindowEnd == that._timeWindowEnd && Objects.equals(
        _normalizedSql, that._normalizedSql) && Objects.equals(_queryOptions, that._queryOptions);
  }

  @Override
  public int hashCode() {
    return _hashCode;
  }

  @Override
  public String toString() {
    return "QueryCacheKey{" + "sql='" + _normalizedSql.substring(0, Math.min(50, _normalizedSql.length())) + "...'"
        + ", timeWindow=[" + _timeWindowStart + "," + _timeWindowEnd + "]" + ", options=" + _queryOptions + '}';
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
