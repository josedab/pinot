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

import org.apache.pinot.spi.env.PinotConfiguration;


/**
 * Configuration for query result caching.
 */
public class QueryResultCacheConfig {
  private static final String CONFIG_PREFIX = "pinot.broker.query.result.cache.";

  // Config keys
  public static final String ENABLED_KEY = CONFIG_PREFIX + "enabled";
  public static final String MAX_SIZE_MB_KEY = CONFIG_PREFIX + "max.size.mb";
  public static final String DEFAULT_TTL_MINUTES_KEY = CONFIG_PREFIX + "ttl.minutes";
  public static final String MAX_RESULT_SIZE_MB_KEY = CONFIG_PREFIX + "max.result.size.mb";
  public static final String TIME_WINDOW_GRANULARITY_MS_KEY = CONFIG_PREFIX + "time.window.granularity.ms";
  public static final String PROVIDER_KEY = CONFIG_PREFIX + "provider";

  // Default values
  private static final boolean DEFAULT_ENABLED = false;
  private static final int DEFAULT_MAX_SIZE_MB = 512;
  private static final int DEFAULT_TTL_MINUTES = 10;
  private static final int DEFAULT_MAX_RESULT_SIZE_MB = 10;
  private static final long DEFAULT_TIME_WINDOW_GRANULARITY_MS = 60000; // 1 minute
  private static final String DEFAULT_PROVIDER = "local";

  private final boolean _enabled;
  private final int _maxSizeMB;
  private final int _defaultTtlMinutes;
  private final int _maxResultSizeMB;
  private final long _timeWindowGranularityMs;
  private final String _provider;

  public QueryResultCacheConfig(PinotConfiguration config) {
    _enabled = config.getProperty(ENABLED_KEY, DEFAULT_ENABLED);
    _maxSizeMB = config.getProperty(MAX_SIZE_MB_KEY, DEFAULT_MAX_SIZE_MB);
    _defaultTtlMinutes = config.getProperty(DEFAULT_TTL_MINUTES_KEY, DEFAULT_TTL_MINUTES);
    _maxResultSizeMB = config.getProperty(MAX_RESULT_SIZE_MB_KEY, DEFAULT_MAX_RESULT_SIZE_MB);
    _timeWindowGranularityMs =
        config.getProperty(TIME_WINDOW_GRANULARITY_MS_KEY, DEFAULT_TIME_WINDOW_GRANULARITY_MS);
    _provider = config.getProperty(PROVIDER_KEY, DEFAULT_PROVIDER);
  }

  public boolean isEnabled() {
    return _enabled;
  }

  public int getMaxSizeMB() {
    return _maxSizeMB;
  }

  public int getDefaultTtlMinutes() {
    return _defaultTtlMinutes;
  }

  public int getMaxResultSizeMB() {
    return _maxResultSizeMB;
  }

  public long getTimeWindowGranularityMs() {
    return _timeWindowGranularityMs;
  }

  public String getProvider() {
    return _provider;
  }

  /**
   * Calculates TTL based on query time range.
   * Recent queries get shorter TTLs, historical queries get longer TTLs.
   */
  public int calculateTtl(long queryEndTime) {
    long currentTime = System.currentTimeMillis();
    long age = currentTime - queryEndTime;

    // Recent data (< 1 hour old): 1 min TTL
    if (age < 3600000) {
      return 1;
    }
    // Recent data (< 1 day old): 5 min TTL
    else if (age < 86400000) {
      return 5;
    }
    // Historical data: default TTL
    else {
      return _defaultTtlMinutes;
    }
  }

  @Override
  public String toString() {
    return "QueryResultCacheConfig{" + "enabled=" + _enabled + ", maxSizeMB=" + _maxSizeMB + ", defaultTtlMinutes="
        + _defaultTtlMinutes + ", maxResultSizeMB=" + _maxResultSizeMB + ", timeWindowGranularityMs="
        + _timeWindowGranularityMs + ", provider='" + _provider + '\'' + '}';
  }
}
