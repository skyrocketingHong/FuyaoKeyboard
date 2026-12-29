#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../Native"
exec python3 build.py
