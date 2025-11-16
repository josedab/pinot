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

# Wait for Pinot services to be healthy
# This script polls service health endpoints until they respond successfully
#
# Usage: ./scripts/wait-for-pinot.sh [timeout_seconds]
# Default timeout: 300 seconds (5 minutes)

set -e

# Configuration
TIMEOUT=${1:-300}
SLEEP_INTERVAL=5

CONTROLLER_URL="http://localhost:9000/health"
BROKER_URL="http://localhost:8099/health"
SERVER_URL="http://localhost:8098/health"

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m' # No Color

# Function to check if a service is healthy
check_service() {
  local url=$1
  local name=$2

  if curl -s -f "$url" >/dev/null 2>&1; then
    return 0
  else
    return 1
  fi
}

# Function to wait for a service
wait_for_service() {
  local url=$1
  local name=$2
  local elapsed=0

  echo -n "Waiting for $name to be ready..."

  while [ $elapsed -lt $TIMEOUT ]; do
    if check_service "$url" "$name"; then
      echo -e " ${GREEN}✓${NC}"
      return 0
    fi

    echo -n "."
    sleep $SLEEP_INTERVAL
    elapsed=$((elapsed + SLEEP_INTERVAL))
  done

  echo -e " ${RED}✗${NC}"
  echo -e "${RED}Timeout waiting for $name after ${TIMEOUT}s${NC}"
  return 1
}

# Function to show service logs on failure
show_logs() {
  local service=$1
  echo ""
  echo -e "${YELLOW}Last 20 lines of $service logs:${NC}"
  docker-compose logs --tail=20 "$service" || true
}

# Main execution
main() {
  echo "Waiting for Pinot services to be ready (timeout: ${TIMEOUT}s)..."
  echo ""

  # Check if docker-compose is running
  if ! docker-compose ps >/dev/null 2>&1; then
    echo -e "${RED}Error: docker-compose services are not running${NC}"
    echo "Start services with: docker-compose up -d"
    exit 1
  fi

  # Wait for each service in order
  FAILED=false

  # 1. Controller (must be up first)
  if ! wait_for_service "$CONTROLLER_URL" "Controller"; then
    show_logs "pinot-controller"
    FAILED=true
  fi

  # 2. Broker (depends on controller)
  if ! wait_for_service "$BROKER_URL" "Broker"; then
    show_logs "pinot-broker"
    FAILED=true
  fi

  # 3. Server (depends on controller)
  if ! wait_for_service "$SERVER_URL" "Server"; then
    show_logs "pinot-server"
    FAILED=true
  fi

  echo ""

  if [ "$FAILED" = true ]; then
    echo -e "${RED}Some services failed to start${NC}"
    echo ""
    echo "Troubleshooting:"
    echo "  1. Check logs: docker-compose logs [controller|broker|server]"
    echo "  2. Check container status: docker-compose ps"
    echo "  3. Check ZooKeeper: docker-compose logs zookeeper"
    echo "  4. Restart services: docker-compose restart"
    echo ""
    exit 1
  else
    echo -e "${GREEN}All services are ready!${NC}"
    echo ""
    echo "Access Points:"
    echo "  Controller UI: http://localhost:9000"
    echo "  Query Console: http://localhost:9000/query"
    echo ""
    return 0
  fi
}

# Run main function
main
