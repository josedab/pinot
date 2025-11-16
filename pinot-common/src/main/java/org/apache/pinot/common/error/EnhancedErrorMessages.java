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
package org.apache.pinot.common.error;

import java.io.IOException;
import javax.annotation.Nullable;


/**
 * Enhanced error message formatter for Apache Pinot.
 * Provides user-friendly error messages with troubleshooting guidance.
 *
 * <p>Usage:
 * <pre>
 * {@code
 * try {
 *   loadSegment(segmentFile);
 * } catch (IOException e) {
 *   String message = EnhancedErrorMessages.formatSegmentLoadError(e, segmentName);
 *   throw new RuntimeException(message, e);
 * }
 * }
 * </pre>
 */
public class EnhancedErrorMessages {

  private static final String DOCS_BASE_URL = "https://docs.pinot.apache.org";
  private static final String SLACK_URL = "https://apache-pinot.slack.com/archives/troubleshooting";
  private static final String GITHUB_ISSUES_URL = "https://github.com/apache/pinot/issues";

  /**
   * Format segment load error with helpful troubleshooting information.
   */
  public static String formatSegmentLoadError(Throwable cause, String segmentName) {
    return formatSegmentLoadError(cause, segmentName, null);
  }

  /**
   * Format segment load error with helpful troubleshooting information.
   *
   * @param cause the underlying exception
   * @param segmentName name of the segment that failed to load
   * @param segmentPath optional path to the segment file
   */
  public static String formatSegmentLoadError(Throwable cause, String segmentName,
      @Nullable String segmentPath) {
    StringBuilder sb = new StringBuilder();
    sb.append("❌ Failed to load segment: ").append(segmentName).append("\n\n");

    // Analyze cause and provide specific guidance
    if (cause instanceof IOException) {
      sb.append("Possible causes:\n");
      sb.append("  1. Segment file corrupted or missing\n");
      sb.append("  2. Insufficient disk space\n");
      sb.append("  3. File permissions issue\n");
      sb.append("  4. Network issues if loading from remote storage\n\n");

      sb.append("Troubleshooting:\n");
      sb.append("  - Check if segment exists:\n");
      if (segmentPath != null) {
        sb.append("    ls -lh ").append(segmentPath).append("\n");
      }
      sb.append("  - Verify segment integrity:\n");
      sb.append("    bin/pinot-admin.sh VerifySegment -segmentDir <path>\n");
      sb.append("  - Check disk space:\n");
      sb.append("    df -h\n");
      sb.append("  - Review server logs:\n");
      sb.append("    tail -f logs/pinot-server.log\n");
    } else if (cause.getClass().getSimpleName().contains("Version")) {
      sb.append("Possible causes:\n");
      sb.append("  1. Incompatible segment version\n");
      sb.append("  2. Pinot version upgrade/downgrade issue\n");
      sb.append("  3. Segment created with newer Pinot version\n\n");

      sb.append("Troubleshooting:\n");
      sb.append("  - Check Pinot version:\n");
      sb.append("    bin/pinot-admin.sh version\n");
      sb.append("  - Rebuild segment with current version:\n");
      sb.append("    bin/pinot-admin.sh CreateSegment ...\n");
      sb.append("  - See version compatibility:\n");
      sb.append("    ").append(DOCS_BASE_URL).append("/operators/operating-pinot/segment-versions\n");
    } else {
      sb.append("Possible causes:\n");
      sb.append("  1. Invalid segment format\n");
      sb.append("  2. Missing index files\n");
      sb.append("  3. Corrupted metadata\n\n");

      sb.append("Troubleshooting:\n");
      sb.append("  - Verify segment structure:\n");
      sb.append("    bin/pinot-admin.sh ShowSegmentMetadata -segmentDir <path>\n");
      sb.append("  - Check server logs for details:\n");
      sb.append("    tail -f logs/pinot-server.log\n");
    }

    sb.append("\nFor more help:\n");
    sb.append("  - Slack: ").append(SLACK_URL).append("\n");
    sb.append("  - GitHub: ").append(GITHUB_ISSUES_URL).append("\n");
    sb.append("  - Docs: ").append(DOCS_BASE_URL).append("\n");

    sb.append("\nOriginal error: ").append(cause.getClass().getSimpleName())
        .append(": ").append(cause.getMessage());

    return sb.toString();
  }

  /**
   * Format query execution error with helpful troubleshooting information.
   */
  public static String formatQueryExecutionError(Throwable cause, String query) {
    StringBuilder sb = new StringBuilder();
    sb.append("❌ Query execution failed\n\n");

    sb.append("Query:\n");
    sb.append("  ").append(truncateQuery(query)).append("\n\n");

    if (cause.getMessage() != null && cause.getMessage().contains("timeout")) {
      sb.append("Cause: Query timeout\n\n");
      sb.append("Possible solutions:\n");
      sb.append("  1. Add time range filter to reduce data scanned\n");
      sb.append("  2. Use indexes on filter columns\n");
      sb.append("  3. Increase query timeout:\n");
      sb.append("     SET timeoutMs = 60000;\n");
      sb.append("  4. Optimize query (avoid SELECT *)\n");
    } else if (cause.getMessage() != null && cause.getMessage().contains("memory")) {
      sb.append("Cause: Out of memory\n\n");
      sb.append("Possible solutions:\n");
      sb.append("  1. Reduce GROUP BY cardinality\n");
      sb.append("  2. Add LIMIT clause\n");
      sb.append("  3. Filter data to reduce result set\n");
      sb.append("  4. Increase broker/server heap size\n");
    } else {
      sb.append("Troubleshooting:\n");
      sb.append("  - Enable query tracing:\n");
      sb.append("    SELECT /*+ trace */ ...\n");
      sb.append("  - Check broker logs:\n");
      sb.append("    tail -f logs/pinot-broker.log\n");
      sb.append("  - Check server logs:\n");
      sb.append("    tail -f logs/pinot-server.log\n");
    }

    sb.append("\nQuery optimization guide:\n");
    sb.append("  ").append(DOCS_BASE_URL).append("/users/user-guide-query/query-optimization\n");

    sb.append("\nOriginal error: ").append(cause.getMessage());

    return sb.toString();
  }

  /**
   * Format table creation error with helpful troubleshooting information.
   */
  public static String formatTableCreationError(Throwable cause, String tableName) {
    StringBuilder sb = new StringBuilder();
    sb.append("❌ Failed to create table: ").append(tableName).append("\n\n");

    if (cause.getMessage() != null && cause.getMessage().toLowerCase().contains("schema")) {
      sb.append("Cause: Schema validation failed\n\n");
      sb.append("Common issues:\n");
      sb.append("  1. Schema doesn't exist - create it first:\n");
      sb.append("     POST /schemas with schema JSON\n");
      sb.append("  2. Schema name mismatch in table config\n");
      sb.append("  3. Invalid column types or names\n\n");

      sb.append("Troubleshooting:\n");
      sb.append("  - List existing schemas:\n");
      sb.append("    curl http://localhost:9000/schemas\n");
      sb.append("  - Validate schema JSON:\n");
      sb.append("    bin/pinot-admin.sh ValidateSchema -schemaFile <file>\n");
    } else if (cause.getMessage() != null && cause.getMessage().toLowerCase().contains("validation")) {
      sb.append("Cause: Table config validation failed\n\n");
      sb.append("Common issues:\n");
      sb.append("  1. Invalid JSON format\n");
      sb.append("  2. Missing required fields\n");
      sb.append("  3. Invalid configuration values\n\n");

      sb.append("Troubleshooting:\n");
      sb.append("  - Validate table config:\n");
      sb.append("    bin/pinot-admin.sh ValidateTableConfig -tableConfigFile <file>\n");
      sb.append("  - Check examples:\n");
      sb.append("    examples/batch/*/table_config.json\n");
    } else {
      sb.append("Troubleshooting:\n");
      sb.append("  - Check controller logs:\n");
      sb.append("    tail -f logs/pinot-controller.log\n");
      sb.append("  - Verify ZooKeeper connectivity:\n");
      sb.append("    bin/pinot-admin.sh ZkExplorer -zkAddress localhost:2181\n");
    }

    sb.append("\nTable configuration guide:\n");
    sb.append("  ").append(DOCS_BASE_URL).append("/configuration-reference/table\n");

    sb.append("\nOriginal error: ").append(cause.getMessage());

    return sb.toString();
  }

  /**
   * Format connection error with helpful troubleshooting information.
   */
  public static String formatConnectionError(Throwable cause, String targetService, String host, int port) {
    StringBuilder sb = new StringBuilder();
    sb.append("❌ Failed to connect to ").append(targetService).append("\n\n");

    sb.append("Target: ").append(host).append(":").append(port).append("\n\n");

    sb.append("Possible causes:\n");
    sb.append("  1. Service is not running\n");
    sb.append("  2. Wrong host or port\n");
    sb.append("  3. Network/firewall blocking connection\n");
    sb.append("  4. Service is still starting up\n\n");

    sb.append("Troubleshooting:\n");
    sb.append("  - Check if service is running:\n");
    sb.append("    ps aux | grep pinot\n");
    sb.append("  - Test connectivity:\n");
    sb.append("    nc -zv ").append(host).append(" ").append(port).append("\n");
    sb.append("    curl http://").append(host).append(":").append(port).append("/health\n");
    sb.append("  - Check service logs\n");
    sb.append("  - Verify configuration matches deployment\n");

    sb.append("\nOriginal error: ").append(cause.getMessage());

    return sb.toString();
  }

  /**
   * Truncate long queries for display.
   */
  private static String truncateQuery(String query) {
    if (query.length() <= 200) {
      return query;
    }
    return query.substring(0, 197) + "...";
  }

  private EnhancedErrorMessages() {
    // Utility class
  }
}
