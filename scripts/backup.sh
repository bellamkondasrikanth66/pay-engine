#!/usr/bin/env bash
# Creates, checks and restores backups of all databases. Without arguments, it explains its commands.
set -euo pipefail
exec python3 "$(dirname "$0")/../infrastructure/operations/backup.py" "$@"
