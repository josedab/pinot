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

# Script to run critical PR benchmarks
# This runs a subset of benchmarks optimized for quick feedback in PRs

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PERF_DIR="$(dirname "$SCRIPT_DIR")"
PROJECT_ROOT="$(dirname "$PERF_DIR")"

# Configuration
BENCHMARKS_JAR="${PERF_DIR}/target/benchmarks.jar"
OUTPUT_FILE="${1:-results-pr.json}"
WARMUP_ITERATIONS="${WARMUP_ITERATIONS:-2}"
MEASUREMENT_ITERATIONS="${MEASUREMENT_ITERATIONS:-3}"
FORKS="${FORKS:-1}"

# Critical benchmarks pattern - these are the most important for PR validation
# Focusing on core performance-critical operations
CRITICAL_BENCHMARKS=(
    ".*Dictionary.*"
    ".*QueryEngine.*"
    ".*FilterOperator.*"
    ".*AggregationOperator.*"
)

echo "========================================="
echo "Running PR Critical Benchmarks"
echo "========================================="
echo "Benchmarks JAR: $BENCHMARKS_JAR"
echo "Output File: $OUTPUT_FILE"
echo "Warmup Iterations: $WARMUP_ITERATIONS"
echo "Measurement Iterations: $MEASUREMENT_ITERATIONS"
echo "Forks: $FORKS"
echo ""

if [ ! -f "$BENCHMARKS_JAR" ]; then
    echo "Error: Benchmarks JAR not found at $BENCHMARKS_JAR"
    echo "Please build the project first with: mvn clean package"
    exit 1
fi

# Combine patterns with OR
PATTERN_REGEX=""
for pattern in "${CRITICAL_BENCHMARKS[@]}"; do
    if [ -z "$PATTERN_REGEX" ]; then
        PATTERN_REGEX="$pattern"
    else
        PATTERN_REGEX="${PATTERN_REGEX}|${pattern}"
    fi
done

echo "Running benchmarks matching pattern: $PATTERN_REGEX"
echo ""

# Run JMH benchmarks
java -jar "$BENCHMARKS_JAR" \
    "$PATTERN_REGEX" \
    -rf json \
    -rff "$OUTPUT_FILE" \
    -wi "$WARMUP_ITERATIONS" \
    -i "$MEASUREMENT_ITERATIONS" \
    -f "$FORKS" \
    -jvmArgs "-Xms4g -Xmx4g" \
    || {
        echo "Warning: Some benchmarks may have failed, but continuing..."
        exit_code=$?
    }

echo ""
echo "========================================="
echo "Benchmarks Complete!"
echo "========================================="
echo "Results written to: $OUTPUT_FILE"

# Count how many benchmarks were run
if [ -f "$OUTPUT_FILE" ]; then
    benchmark_count=$(grep -c '"benchmark"' "$OUTPUT_FILE" || echo "0")
    echo "Total benchmarks executed: $benchmark_count"
fi

exit ${exit_code:-0}
