#!/usr/bin/env bash
set -euo pipefail
repo_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$repo_dir"
python3 -m unittest discover -s scripts/apigee/tests -p 'test_*.py' -v
node --test scripts/apigee/tests/policies.test.js
python3 scripts/apigee/build.py --config deploy/apigee/catalog/config.example.json
printf '%s\n' 'Offline source/policy checks passed. Native Apigee policies and managed deployment are separate runtime checks.'
