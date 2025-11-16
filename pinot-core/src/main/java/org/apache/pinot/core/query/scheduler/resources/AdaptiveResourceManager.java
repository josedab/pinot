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
package org.apache.pinot.core.query.scheduler.resources;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.pinot.core.query.request.ServerQueryRequest;
import org.apache.pinot.core.query.scheduler.SchedulerGroupAccountant;
import org.apache.pinot.spi.env.PinotConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * Adaptive resource manager that dynamically adjusts thread pool sizes based on query latency.
 *
 * This implementation monitors P99 latency in a sliding window and adjusts thread pool sizes
 * to maintain target latency while optimizing resource utilization. The tuning algorithm
 * gradually increases threads when latency is too high and decreases threads when latency
 * is comfortably below target.
 */
public class AdaptiveResourceManager extends ResourceManager {
  private static final Logger LOGGER = LoggerFactory.getLogger(AdaptiveResourceManager.class);

  private static final String ADAPTIVE_ENABLED_KEY = "adaptive.enabled";
  private static final String MIN_RUNNER_THREADS_KEY = "adaptive.min_runner_threads";
  private static final String MAX_RUNNER_THREADS_KEY = "adaptive.max_runner_threads";
  private static final String TARGET_P99_LATENCY_MS_KEY = "adaptive.target_p99_latency_ms";
  private static final String TUNING_INTERVAL_SECONDS_KEY = "adaptive.tuning_interval_seconds";

  private static final boolean DEFAULT_ADAPTIVE_ENABLED = false;
  private static final double DEFAULT_TARGET_P99_LATENCY_MS = 100.0;
  private static final int DEFAULT_TUNING_INTERVAL_SECONDS = 10;

  private final boolean _adaptiveEnabled;
  private final int _minRunnerThreads;
  private final int _maxRunnerThreads;
  private final double _targetP99LatencyMs;
  private final LatencyTracker _latencyTracker;
  private final ScheduledExecutorService _tuningExecutor;
  private final AtomicInteger _currentThreadLimit;

  public AdaptiveResourceManager(PinotConfiguration config) {
    super(config);

    _adaptiveEnabled = config.getProperty(ADAPTIVE_ENABLED_KEY, DEFAULT_ADAPTIVE_ENABLED);
    int numCores = Runtime.getRuntime().availableProcessors();
    _minRunnerThreads = config.getProperty(MIN_RUNNER_THREADS_KEY, numCores);
    _maxRunnerThreads = config.getProperty(MAX_RUNNER_THREADS_KEY, numCores * 2);
    _targetP99LatencyMs = config.getProperty(TARGET_P99_LATENCY_MS_KEY, DEFAULT_TARGET_P99_LATENCY_MS);
    int tuningIntervalSeconds = config.getProperty(TUNING_INTERVAL_SECONDS_KEY, DEFAULT_TUNING_INTERVAL_SECONDS);

    _currentThreadLimit = new AtomicInteger(_numQueryRunnerThreads);
    _latencyTracker = new LatencyTracker(60000); // 1-minute sliding window

    if (_adaptiveEnabled) {
      LOGGER.info("Adaptive resource management enabled with target P99 latency: {}ms, "
              + "min threads: {}, max threads: {}, tuning interval: {}s",
          _targetP99LatencyMs, _minRunnerThreads, _maxRunnerThreads, tuningIntervalSeconds);

      _tuningExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "adaptive-resource-tuner");
        thread.setDaemon(true);
        return thread;
      });

      _tuningExecutor.scheduleAtFixedRate(this::tune, tuningIntervalSeconds,
          tuningIntervalSeconds, TimeUnit.SECONDS);
    } else {
      LOGGER.info("Adaptive resource management disabled, using static thread limits");
      _tuningExecutor = null;
    }
  }

  @Override
  public void stop() {
    if (_tuningExecutor != null) {
      _tuningExecutor.shutdownNow();
    }
    super.stop();
  }

  /**
   * Record query latency for adaptive tuning.
   */
  public void recordQueryLatency(long latencyMs) {
    if (_adaptiveEnabled) {
      _latencyTracker.record(latencyMs);
    }
  }

  /**
   * Tune thread pool size based on observed latency.
   */
  private void tune() {
    try {
      double p99Latency = _latencyTracker.getP99LatencyMs();
      int currentThreads = _currentThreadLimit.get();

      // Only tune if we have enough data
      if (p99Latency <= 0) {
        return;
      }

      if (p99Latency > _targetP99LatencyMs * 1.2) {
        // Latency too high, increase threads
        int newThreads = Math.min(currentThreads + 1, _maxRunnerThreads);
        if (newThreads > currentThreads) {
          _currentThreadLimit.set(newThreads);
          LOGGER.info("Increased thread limit: {} → {} (P99: {:.2f}ms, target: {:.2f}ms)",
              currentThreads, newThreads, p99Latency, _targetP99LatencyMs);
        }
      } else if (p99Latency < _targetP99LatencyMs * 0.8 && currentThreads > _minRunnerThreads) {
        // Latency comfortable, decrease threads to save resources
        int newThreads = Math.max(currentThreads - 1, _minRunnerThreads);
        if (newThreads < currentThreads) {
          _currentThreadLimit.set(newThreads);
          LOGGER.info("Decreased thread limit: {} → {} (P99: {:.2f}ms, target: {:.2f}ms)",
              currentThreads, newThreads, p99Latency, _targetP99LatencyMs);
        }
      }
    } catch (Exception e) {
      LOGGER.error("Error during adaptive tuning", e);
    }
  }

  @Override
  public QueryExecutorService getExecutorService(ServerQueryRequest query, SchedulerGroupAccountant accountant) {
    // Use the adaptive thread limit if enabled, otherwise use the configured limit
    int threadLimit = _adaptiveEnabled ? _currentThreadLimit.get() : _numQueryRunnerThreads;
    int spareThreads = Math.max(1, threadLimit - accountant.totalReservedThreads());

    accountant.addReservedThreads(spareThreads);
    return new BoundedAccountingExecutor(_queryWorkers, spareThreads, accountant);
  }

  @Override
  public int getTableThreadsHardLimit() {
    return _adaptiveEnabled ? _currentThreadLimit.get() : _numQueryRunnerThreads;
  }

  @Override
  public int getTableThreadsSoftLimit() {
    // Soft limit is 80% of hard limit
    return (int) (getTableThreadsHardLimit() * 0.8);
  }

  /**
   * Tracks query latencies in a sliding time window and calculates percentiles.
   */
  private static class LatencyTracker {
    private static final int MAX_ENTRIES = 10000; // Limit memory usage

    private final List<LatencyEntry> _entries;
    private final long _windowMs;

    LatencyTracker(long windowMs) {
      _entries = Collections.synchronizedList(new ArrayList<>());
      _windowMs = windowMs;
    }

    void record(long latencyMs) {
      long now = System.currentTimeMillis();
      _entries.add(new LatencyEntry(now, latencyMs));

      // Evict old entries and limit size
      evictOld(now);
    }

    double getP99LatencyMs() {
      long now = System.currentTimeMillis();
      evictOld(now);

      List<Long> latencies = new ArrayList<>();
      synchronized (_entries) {
        for (LatencyEntry entry : _entries) {
          latencies.add(entry.latencyMs);
        }
      }

      if (latencies.isEmpty()) {
        return 0.0;
      }

      Collections.sort(latencies);
      int p99Index = (int) (latencies.size() * 0.99);
      return latencies.get(Math.min(p99Index, latencies.size() - 1));
    }

    private void evictOld(long now) {
      synchronized (_entries) {
        _entries.removeIf(entry -> now - entry.timestamp > _windowMs);

        // Also limit total size to prevent memory issues
        while (_entries.size() > MAX_ENTRIES) {
          _entries.remove(0);
        }
      }
    }

    private static class LatencyEntry {
      final long timestamp;
      final long latencyMs;

      LatencyEntry(long timestamp, long latencyMs) {
        this.timestamp = timestamp;
        this.latencyMs = latencyMs;
      }
    }
  }
}
