#!/usr/bin/env bash
# Builds, checks and deploys releases. Without arguments, it explains its commands.
set -euo pipefail
exec python3 "$(dirname "$0")/../infrastructure/operations/release.py" "$@"
