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

import org.apache.pinot.spi.env.PinotConfiguration;


/**
 * Configuration for segment-level caching.
 */
public class SegmentCacheConfig {
  private static final String CONFIG_PREFIX = "pinot.server.segment.cache.";

  // Config keys
  public static final String ENABLED_KEY = CONFIG_PREFIX + "enabled";
  public static final String MAX_MEMORY_GB_KEY = CONFIG_PREFIX + "max.memory.gb";
  public static final String EXPIRATION_MINUTES_KEY = CONFIG_PREFIX + "expiration.minutes";
  public static final String PREWARMING_ENABLED_KEY = CONFIG_PREFIX + "prewarming.enabled";
  public static final String PREWARMING_INTERVAL_MINUTES_KEY = CONFIG_PREFIX + "prewarming.interval.minutes";
  public static final String PREWARMING_TOP_SEGMENTS_KEY = CONFIG_PREFIX + "prewarming.top.segments";

  // Default values
  private static final boolean DEFAULT_ENABLED = false;
  private static final int DEFAULT_MAX_MEMORY_GB = 8;
  private static final int DEFAULT_EXPIRATION_MINUTES = 30;
  private static final boolean DEFAULT_PREWARMING_ENABLED = false;
  private static final int DEFAULT_PREWARMING_INTERVAL_MINUTES = 60;
  private static final int DEFAULT_PREWARMING_TOP_SEGMENTS = 100;

  private final boolean _enabled;
  private final long _maxMemoryBytes;
  private final int _expirationMinutes;
  private final boolean _prewarmingEnabled;
  private final int _prewarmingIntervalMinutes;
  private final int _prewarmingTopSegments;

  public SegmentCacheConfig(PinotConfiguration config) {
    _enabled = config.getProperty(ENABLED_KEY, DEFAULT_ENABLED);
    int maxMemoryGB = config.getProperty(MAX_MEMORY_GB_KEY, DEFAULT_MAX_MEMORY_GB);
    _maxMemoryBytes = maxMemoryGB * 1024L * 1024L * 1024L;
    _expirationMinutes = config.getProperty(EXPIRATION_MINUTES_KEY, DEFAULT_EXPIRATION_MINUTES);
    _prewarmingEnabled = config.getProperty(PREWARMING_ENABLED_KEY, DEFAULT_PREWARMING_ENABLED);
    _prewarmingIntervalMinutes =
        config.getProperty(PREWARMING_INTERVAL_MINUTES_KEY, DEFAULT_PREWARMING_INTERVAL_MINUTES);
    _prewarmingTopSegments = config.getProperty(PREWARMING_TOP_SEGMENTS_KEY, DEFAULT_PREWARMING_TOP_SEGMENTS);
  }

  public boolean isEnabled() {
    return _enabled;
  }

  public long getMaxMemoryBytes() {
    return _maxMemoryBytes;
  }

  public int getExpirationMinutes() {
    return _expirationMinutes;
  }

  public boolean isPrewarmingEnabled() {
    return _prewarmingEnabled;
  }

  public int getPrewarmingIntervalMinutes() {
    return _prewarmingIntervalMinutes;
  }

  public int getPrewarmingTopSegments() {
    return _prewarmingTopSegments;
  }

  @Override
  public String toString() {
    return "SegmentCacheConfig{" + "enabled=" + _enabled + ", maxMemoryGB=" + (_maxMemoryBytes / (1024 * 1024 * 1024))
        + ", expirationMinutes=" + _expirationMinutes + ", prewarmingEnabled=" + _prewarmingEnabled
        + ", prewarmingIntervalMinutes=" + _prewarmingIntervalMinutes + ", prewarmingTopSegments="
        + _prewarmingTopSegments + '}';
  }
}
