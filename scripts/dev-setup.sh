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

# Apache Pinot Development Environment Setup Script
# This script sets up a complete Pinot development environment using Docker
#
# Usage: ./scripts/dev-setup.sh [options]
# Options:
#   --skip-build    Skip Maven build step
#   --rebuild       Force rebuild Docker images
#   --clean         Stop and remove all containers and volumes
#   --help          Show this help message

set -e

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Emoji support (works on macOS and Linux)
ROCKET="🚀"
PACKAGE="📦"
DOCKER="🐳"
CHECK="✅"
CROSS="❌"
CLOCK="⏳"
INFO="ℹ️"
WARN="⚠️"

# Script options
SKIP_BUILD=false
REBUILD=false
CLEAN=false

# Parse command line arguments
while [[ $# -gt 0 ]]; do
  case $1 in
    --skip-build)
      SKIP_BUILD=true
      shift
      ;;
    --rebuild)
      REBUILD=true
      shift
      ;;
    --clean)
      CLEAN=true
      shift
      ;;
    --help)
      echo "Apache Pinot Development Environment Setup"
      echo ""
      echo "Usage: $0 [options]"
      echo ""
      echo "Options:"
      echo "  --skip-build    Skip Maven build step"
      echo "  --rebuild       Force rebuild Docker images"
      echo "  --clean         Stop and remove all containers and volumes"
      echo "  --help          Show this help message"
      echo ""
      echo "Examples:"
      echo "  $0                    # Full setup with build"
      echo "  $0 --skip-build       # Use existing build"
      echo "  $0 --rebuild          # Rebuild Docker images"
      echo "  $0 --clean            # Clean up environment"
      exit 0
      ;;
    *)
      echo -e "${RED}${CROSS} Unknown option: $1${NC}"
      echo "Use --help for usage information"
      exit 1
      ;;
  esac
done

# Function to print colored messages
print_step() {
  echo -e "${BLUE}${1}${NC} ${2}"
}

print_success() {
  echo -e "${GREEN}${CHECK} ${1}${NC}"
}

print_error() {
  echo -e "${RED}${CROSS} ${1}${NC}"
}

print_warning() {
  echo -e "${YELLOW}${WARN} ${1}${NC}"
}

print_info() {
  echo -e "${BLUE}${INFO} ${1}${NC}"
}

# Check if command exists
command_exists() {
  command -v "$1" >/dev/null 2>&1
}

# Clean up function
cleanup_environment() {
  print_step "$DOCKER" "Cleaning up Docker environment..."

  if docker-compose ps -q >/dev/null 2>&1; then
    print_info "Stopping containers..."
    docker-compose down -v
    print_success "Containers stopped and volumes removed"
  else
    print_info "No running containers found"
  fi

  if [ "$REBUILD" = true ]; then
    print_info "Removing Docker images..."
    docker-compose down --rmi local || true
    print_success "Docker images removed"
  fi
}

# Main setup function
main() {
  echo ""
  print_step "$ROCKET" "Setting up Apache Pinot development environment..."
  echo ""

  # Handle cleanup
  if [ "$CLEAN" = true ]; then
    cleanup_environment
    print_success "Environment cleaned successfully!"
    exit 0
  fi

  # Check prerequisites
  print_step "$INFO" "Checking prerequisites..."

  if ! command_exists docker; then
    print_error "Docker is required but not installed."
    print_info "Install from: https://docs.docker.com/get-docker/"
    exit 1
  fi
  print_success "Docker found: $(docker --version | cut -d' ' -f3)"

  if ! command_exists docker-compose; then
    print_error "Docker Compose is required but not installed."
    print_info "Install from: https://docs.docker.com/compose/install/"
    exit 1
  fi
  print_success "Docker Compose found: $(docker-compose --version | cut -d' ' -f3)"

  # Check if Docker daemon is running
  if ! docker info >/dev/null 2>&1; then
    print_error "Docker daemon is not running. Please start Docker."
    exit 1
  fi
  print_success "Docker daemon is running"

  # Build Pinot if not skipped
  if [ "$SKIP_BUILD" = false ]; then
    print_step "$PACKAGE" "Building Apache Pinot..."
    print_info "This may take 15-30 minutes on first build..."

    if ! command_exists mvn; then
      print_error "Maven is required for building but not installed."
      print_info "Install Maven or use --skip-build if you have a pre-built distribution"
      exit 1
    fi

    # Use fast-dev profile for quicker builds
    if mvn clean install -DskipTests -Pfast-dev; then
      print_success "Build completed successfully"
    else
      print_error "Build failed. Check the output above for errors."
      exit 1
    fi
  else
    print_info "Skipping build (using existing binaries)"

    # Verify distribution exists
    if [ ! -d "pinot-distribution/target" ]; then
      print_error "No build found. Run without --skip-build first."
      exit 1
    fi
  fi

  # Stop any running containers
  print_step "$DOCKER" "Preparing Docker environment..."
  docker-compose down 2>/dev/null || true

  # Build/rebuild Docker images
  if [ "$REBUILD" = true ]; then
    print_info "Rebuilding Docker images (this may take a few minutes)..."
    docker-compose build --no-cache
  else
    print_info "Building Docker images..."
    docker-compose build
  fi
  print_success "Docker images ready"

  # Start services
  print_step "$DOCKER" "Starting Pinot services..."
  print_info "Starting ZooKeeper, Kafka, Controller, Broker, and Server..."

  if docker-compose up -d; then
    print_success "Services started"
  else
    print_error "Failed to start services"
    exit 1
  fi

  # Wait for services to be ready
  print_step "$CLOCK" "Waiting for services to be ready..."
  print_info "This may take 1-2 minutes..."

  # Use wait script if available, otherwise simple sleep
  if [ -f "scripts/wait-for-pinot.sh" ]; then
    bash scripts/wait-for-pinot.sh
  else
    sleep 60
  fi

  # Check if services are healthy
  print_step "$INFO" "Checking service health..."

  # Check controller
  if curl -s http://localhost:9000/health >/dev/null 2>&1; then
    print_success "Controller is healthy"
  else
    print_warning "Controller health check failed (may still be starting)"
  fi

  # Check broker
  if curl -s http://localhost:8099/health >/dev/null 2>&1; then
    print_success "Broker is healthy"
  else
    print_warning "Broker health check failed (may still be starting)"
  fi

  # Check server
  if curl -s http://localhost:8098/health >/dev/null 2>&1; then
    print_success "Server is healthy"
  else
    print_warning "Server health check failed (may still be starting)"
  fi

  echo ""
  print_success "Development environment ready!"
  echo ""
  echo "=========================================="
  echo "  Apache Pinot Development Environment"
  echo "=========================================="
  echo ""
  echo "Access Points:"
  echo "  📊 Controller UI:    http://localhost:9000"
  echo "  🔍 Query Console:    http://localhost:9000/query"
  echo "  📖 API Docs:         http://localhost:9000/help"
  echo "  🐳 Broker:           http://localhost:8099"
  echo "  💾 Server:           http://localhost:8098"
  echo ""
  echo "Useful Commands:"
  echo "  View logs:           docker-compose logs -f [controller|broker|server]"
  echo "  Stop services:       docker-compose down"
  echo "  Restart services:    docker-compose restart"
  echo "  Run tests:           mvn test -Pfast-tests"
  echo "  Clean environment:   ./scripts/dev-setup.sh --clean"
  echo ""
  echo "Next Steps:"
  echo "  1. Open http://localhost:9000 in your browser"
  echo "  2. Try adding a sample table (see examples/)"
  echo "  3. Read .docs/developer/getting-started.md for more info"
  echo ""
  print_info "Happy coding! ${ROCKET}"
  echo ""
}

# Run main function
main
