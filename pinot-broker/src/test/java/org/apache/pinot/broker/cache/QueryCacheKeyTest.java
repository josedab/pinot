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

import java.util.HashMap;
import java.util.Map;
import org.apache.pinot.common.request.BrokerRequest;
import org.apache.pinot.common.request.DataSource;
import org.apache.pinot.common.request.PinotQuery;
import org.testng.annotations.Test;

import static org.testng.Assert.*;


/**
 * Unit tests for QueryCacheKey.
 */
public class QueryCacheKeyTest {

  @Test
  public void testCacheKeyEquality() {
    // Create two identical broker requests
    BrokerRequest request1 = createSampleRequest("SELECT * FROM myTable", null);
    BrokerRequest request2 = createSampleRequest("SELECT * FROM myTable", null);

    long timeWindowGranularity = 60000; // 1 minute

    QueryCacheKey key1 = QueryCacheKey.create(request1, timeWindowGranularity);
    QueryCacheKey key2 = QueryCacheKey.create(request2, timeWindowGranularity);

    // Keys should be equal for identical requests
    assertEquals(key1, key2);
    assertEquals(key1.hashCode(), key2.hashCode());
  }

  @Test
  public void testCacheKeyWithDifferentQueries() {
    BrokerRequest request1 = createSampleRequest("SELECT * FROM myTable", null);
    BrokerRequest request2 = createSampleRequest("SELECT * FROM otherTable", null);

    long timeWindowGranularity = 60000;

    QueryCacheKey key1 = QueryCacheKey.create(request1, timeWindowGranularity);
    QueryCacheKey key2 = QueryCacheKey.create(request2, timeWindowGranularity);

    // Keys should be different for different queries
    assertNotEquals(key1, key2);
  }

  @Test
  public void testCacheKeyWithQueryOptions() {
    Map<String, String> options = new HashMap<>();
    options.put("timeoutMs", "5000");

    BrokerRequest request1 = createSampleRequest("SELECT * FROM myTable", options);
    BrokerRequest request2 = createSampleRequest("SELECT * FROM myTable", null);

    long timeWindowGranularity = 60000;

    QueryCacheKey key1 = QueryCacheKey.create(request1, timeWindowGranularity);
    QueryCacheKey key2 = QueryCacheKey.create(request2, timeWindowGranularity);

    // Keys should be different due to different options
    assertNotEquals(key1, key2);
  }

  @Test
  public void testToString() {
    BrokerRequest request = createSampleRequest("SELECT * FROM myTable", null);
    QueryCacheKey key = QueryCacheKey.create(request, 60000);

    String str = key.toString();
    assertNotNull(str);
    assertTrue(str.contains("QueryCacheKey"));
  }

  /**
   * Helper to create a sample BrokerRequest.
   */
  private BrokerRequest createSampleRequest(String tableName, Map<String, String> queryOptions) {
    BrokerRequest brokerRequest = new BrokerRequest();
    PinotQuery pinotQuery = new PinotQuery();

    DataSource dataSource = new DataSource();
    dataSource.setTableName(tableName);
    pinotQuery.setDataSource(dataSource);

    if (queryOptions != null) {
      pinotQuery.setQueryOptions(queryOptions);
    }

    brokerRequest.setPinotQuery(pinotQuery);
    return brokerRequest;
  }
}
