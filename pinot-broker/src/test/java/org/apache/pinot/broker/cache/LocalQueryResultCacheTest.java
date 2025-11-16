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

import java.util.Arrays;
import java.util.Optional;
import org.apache.pinot.common.datatable.DataTable;
import org.apache.pinot.common.request.BrokerRequest;
import org.apache.pinot.common.request.DataSource;
import org.apache.pinot.common.request.PinotQuery;
import org.apache.pinot.common.response.broker.BrokerResponseNative;
import org.apache.pinot.common.response.broker.ResultTable;
import org.apache.pinot.common.utils.DataSchema;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import static org.testng.Assert.*;


/**
 * Unit tests for LocalQueryResultCache.
 */
public class LocalQueryResultCacheTest {

  private LocalQueryResultCache _cache;

  @BeforeMethod
  public void setUp() {
    _cache = new LocalQueryResultCache(10, 5, 1); // 10MB max, 5 min TTL, 1MB max result
  }

  @AfterMethod
  public void tearDown() {
    if (_cache != null) {
      _cache.close();
    }
  }

  @Test
  public void testCachePutAndGet() {
    QueryCacheKey key = createCacheKey("myTable");
    BrokerResponseNative response = createSampleResponse();

    // Cache miss initially
    Optional<BrokerResponseNative> cached = _cache.get(key);
    assertFalse(cached.isPresent());

    // Put in cache
    _cache.put(key, response, 5);

    // Cache hit
    cached = _cache.get(key);
    assertTrue(cached.isPresent());
    assertEquals(cached.get().getNumRowsResultSet(), response.getNumRowsResultSet());
  }

  @Test
  public void testCacheStats() {
    QueryCacheKey key = createCacheKey("myTable");
    BrokerResponseNative response = createSampleResponse();

    // Initial stats
    QueryResultCache.CacheStats stats = _cache.getStats();
    assertEquals(stats.getHitCount(), 0);
    assertEquals(stats.getMissCount(), 0);

    // Cache miss
    _cache.get(key);
    stats = _cache.getStats();
    assertEquals(stats.getMissCount(), 1);

    // Put and hit
    _cache.put(key, response, 5);
    _cache.get(key);
    stats = _cache.getStats();
    assertEquals(stats.getHitCount(), 1);
    assertTrue(stats.getHitRate() > 0);
  }

  @Test
  public void testCacheClear() {
    QueryCacheKey key = createCacheKey("myTable");
    BrokerResponseNative response = createSampleResponse();

    _cache.put(key, response, 5);
    assertTrue(_cache.get(key).isPresent());

    _cache.clear();
    assertFalse(_cache.get(key).isPresent());
  }

  @Test
  public void testDoesNotCacheErrorResponses() {
    QueryCacheKey key = createCacheKey("myTable");
    BrokerResponseNative response = new BrokerResponseNative();
    response.addException(new RuntimeException("Error"));

    _cache.put(key, response, 5);

    // Should not be cached due to exception
    assertFalse(_cache.get(key).isPresent());
  }

  private QueryCacheKey createCacheKey(String tableName) {
    BrokerRequest request = new BrokerRequest();
    PinotQuery pinotQuery = new PinotQuery();
    DataSource dataSource = new DataSource();
    dataSource.setTableName(tableName);
    pinotQuery.setDataSource(dataSource);
    request.setPinotQuery(pinotQuery);

    return QueryCacheKey.create(request, 60000);
  }

  private BrokerResponseNative createSampleResponse() {
    BrokerResponseNative response = new BrokerResponseNative();

    // Create sample result table
    DataSchema dataSchema = new DataSchema(new String[]{"col1", "col2"},
        new DataSchema.ColumnDataType[]{DataSchema.ColumnDataType.INT, DataSchema.ColumnDataType.STRING});

    ResultTable resultTable = new ResultTable(dataSchema, Arrays.asList(new Object[]{1, "value1"},
        new Object[]{2, "value2"}));

    response.setResultTable(resultTable);
    return response;
  }
}
