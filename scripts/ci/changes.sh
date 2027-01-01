#!/usr/bin/env bash
# Says whether anything but documentation has changed since a commit: changes.sh <commit>
#
# It prints "code=true" or "code=false" for a workflow. In doubt, everything is tested: after a manual start, for a
# new branch, or if the commit is unknown.
set -euo pipefail

before=${1:-}
if [[ ! $before =~ ^[0-9a-f]{40}$ ]] || [[ $before =~ ^0+$ ]] || ! git cat-file -e "$before^{commit}" 2> /dev/null; then
    echo code=true
elif git diff --name-only "$before" HEAD | grep -vE '^docs/|^[^/]+\.md$|^(frontend|performance)/README\.md$' > /dev/null; then
    echo code=true
else
    echo code=false
fi
