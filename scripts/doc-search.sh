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

# Search all documentation files
# Usage: ./scripts/doc-search.sh <search-term>

if [ -z "$1" ]; then
  echo "Usage: $0 <search-term>"
  echo ""
  echo "Example: $0 \"query optimization\""
  exit 1
fi

SEARCH_TERM="$1"

echo "Searching documentation for: $SEARCH_TERM"
echo "=========================================="
echo ""

# Search in all markdown files
grep -r "$SEARCH_TERM" docs/ .docs/ README.md CONTRIBUTING.md \
  --include="*.md" \
  --line-number \
  --color=always \
  --ignore-case \
  | less -R

# If less exits immediately (no results), show a message
if [ ${PIPESTATUS[0]} -ne 0 ]; then
  echo "No results found for: $SEARCH_TERM"
  echo ""
  echo "Try:"
  echo "  - Using different search terms"
  echo "  - Checking external docs: https://docs.pinot.apache.org"
  echo "  - Asking on Slack: https://apache-pinot.slack.com"
fi
