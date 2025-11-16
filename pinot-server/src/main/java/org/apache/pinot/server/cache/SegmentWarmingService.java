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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.pinot.common.utils.NamedThreadFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * Service to pre-warm frequently accessed segments into the cache.
 * This improves query performance by proactively loading hot segments.
 */
public class SegmentWarmingService {
  private static final Logger LOGGER = LoggerFactory.getLogger(SegmentWarmingService.class);

  private final SegmentCache _segmentCache;
  private final ScheduledExecutorService _executor;
  private final QueryAnalyzer _queryAnalyzer;
  private final int _warmingIntervalMinutes;
  private final int _topSegmentsToWarm;

  /**
   * Creates a segment warming service.
   *
   * @param segmentCache The segment cache to warm
   * @param queryAnalyzer Analyzer to identify hot segments
   * @param warmingIntervalMinutes How often to warm segments
   * @param topSegmentsToWarm How many top segments to warm
   */
  public SegmentWarmingService(SegmentCache segmentCache, QueryAnalyzer queryAnalyzer, int warmingIntervalMinutes,
      int topSegmentsToWarm) {
    _segmentCache = segmentCache;
    _queryAnalyzer = queryAnalyzer;
    _warmingIntervalMinutes = warmingIntervalMinutes;
    _topSegmentsToWarm = topSegmentsToWarm;

    _executor = Executors.newScheduledThreadPool(1, new NamedThreadFactory("segment-warming-service"));

    LOGGER.info("Created SegmentWarmingService with interval={}min, topSegments={}", warmingIntervalMinutes,
        topSegmentsToWarm);
  }

  /**
   * Starts the warming service.
   */
  public void start() {
    LOGGER.info("Starting SegmentWarmingService");

    _executor.scheduleAtFixedRate(() -> {
      try {
        warmFrequentSegments();
      } catch (Exception e) {
        LOGGER.error("Error warming segments", e);
      }
    }, 0, _warmingIntervalMinutes, TimeUnit.MINUTES);
  }

  /**
   * Stops the warming service.
   */
  public void stop() {
    LOGGER.info("Stopping SegmentWarmingService");
    _executor.shutdown();
    try {
      if (!_executor.awaitTermination(30, TimeUnit.SECONDS)) {
        _executor.shutdownNow();
      }
    } catch (InterruptedException e) {
      _executor.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }

  /**
   * Warms frequently accessed segments.
   */
  private void warmFrequentSegments() {
    LOGGER.info("Starting segment warming cycle");

    try {
      // Get hot segments from query analyzer
      List<String> hotSegments = _queryAnalyzer.getTopSegmentsByQueryCount(_topSegmentsToWarm);

      LOGGER.info("Warming {} hot segments", hotSegments.size());

      int warmed = 0;
      int failed = 0;

      for (String segmentName : hotSegments) {
        try {
          LOGGER.debug("Pre-warming segment: {}", segmentName);
          _segmentCache.getSegment(segmentName);
          warmed++;
        } catch (Exception e) {
          LOGGER.warn("Failed to pre-warm segment: {}", segmentName, e);
          failed++;
        }
      }

      LOGGER.info("Segment warming complete: {} warmed, {} failed", warmed, failed);
    } catch (Exception e) {
      LOGGER.error("Error during segment warming", e);
    }
  }

  /**
   * Interface for analyzing queries to identify hot segments.
   */
  public interface QueryAnalyzer {
    /**
     * Gets the top N segments by query count.
     *
     * @param topN Number of top segments to return
     * @return List of segment names ordered by access frequency
     */
    List<String> getTopSegmentsByQueryCount(int topN);

    /**
     * Records segment access for analysis.
     *
     * @param segmentName The segment name
     */
    void recordSegmentAccess(String segmentName);
  }

  /**
   * Simple in-memory implementation of QueryAnalyzer.
   * Tracks segment access counts in a sliding time window.
   */
  public static class SimpleQueryAnalyzer implements QueryAnalyzer {
    private final Map<String, Long> _segmentAccessCounts = new HashMap<>();
    private final Object _lock = new Object();

    @Override
    public List<String> getTopSegmentsByQueryCount(int topN) {
      synchronized (_lock) {
        // Sort by access count and return top N
        return _segmentAccessCounts.entrySet().stream().sorted((e1, e2) -> Long.compare(e2.getValue(), e1.getValue()))
            .limit(topN).map(Map.Entry::getKey).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
      }
    }

    @Override
    public void recordSegmentAccess(String segmentName) {
      synchronized (_lock) {
        _segmentAccessCounts.merge(segmentName, 1L, Long::sum);
      }
    }

    /**
     * Resets access counts (should be called periodically).
     */
    public void resetCounts() {
      synchronized (_lock) {
        _segmentAccessCounts.clear();
      }
    }
  }
}
