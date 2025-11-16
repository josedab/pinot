#!/bin/bash
#
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#   http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.
#

# Script to run all benchmarks
# This is intended for nightly runs and provides comprehensive performance data

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PERF_DIR="$(dirname "$SCRIPT_DIR")"
PROJECT_ROOT="$(dirname "$PERF_DIR")"

# Configuration
BENCHMARKS_JAR="${PERF_DIR}/target/benchmarks.jar"
OUTPUT_FILE="${1:-results-all.json}"
WARMUP_ITERATIONS="${WARMUP_ITERATIONS:-3}"
MEASUREMENT_ITERATIONS="${MEASUREMENT_ITERATIONS:-5}"
FORKS="${FORKS:-1}"

echo "========================================="
echo "Running ALL Benchmarks (Nightly)"
echo "========================================="
echo "Benchmarks JAR: $BENCHMARKS_JAR"
echo "Output File: $OUTPUT_FILE"
echo "Warmup Iterations: $WARMUP_ITERATIONS"
echo "Measurement Iterations: $MEASUREMENT_ITERATIONS"
echo "Forks: $FORKS"
echo ""
echo "⚠️  This will take a significant amount of time (60+ minutes)"
echo ""

if [ ! -f "$BENCHMARKS_JAR" ]; then
    echo "Error: Benchmarks JAR not found at $BENCHMARKS_JAR"
    echo "Please build the project first with: mvn clean package"
    exit 1
fi

# Run ALL JMH benchmarks
echo "Starting benchmark execution..."
echo ""

java -jar "$BENCHMARKS_JAR" \
    -rf json \
    -rff "$OUTPUT_FILE" \
    -wi "$WARMUP_ITERATIONS" \
    -i "$MEASUREMENT_ITERATIONS" \
    -f "$FORKS" \
    -jvmArgs "-Xms8g -Xmx8g" \
    || {
        echo "Warning: Some benchmarks may have failed, but continuing..."
        exit_code=$?
    }

echo ""
echo "========================================="
echo "All Benchmarks Complete!"
echo "========================================="
echo "Results written to: $OUTPUT_FILE"

# Count how many benchmarks were run
if [ -f "$OUTPUT_FILE" ]; then
    benchmark_count=$(grep -c '"benchmark"' "$OUTPUT_FILE" || echo "0")
    echo "Total benchmarks executed: $benchmark_count"

    # Show file size
    file_size=$(du -h "$OUTPUT_FILE" | cut -f1)
    echo "Results file size: $file_size"
fi

exit ${exit_code:-0}
