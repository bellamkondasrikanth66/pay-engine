#!/usr/bin/env bash
# Prints the commit of a release, if there is exactly one that may be released or deployed: release_commit.sh <version>
#
# The version must be exact, its tag "v<version>" must exist, and main must contain the commit. So nobody can release
# a branch that was never examined.
set -euo pipefail
version=${1:-}
main=${2:-origin/main}

if [[ ! $version =~ ^(0|[1-9][0-9]{0,5})(\.(0|[1-9][0-9]{0,5})){2}(-[0-9a-z]+(\.[0-9a-z]+)*)?$ ]]; then
    echo "This is not a version such as 1.2.0 or 1.2.0-rc.1" >&2
    exit 1
fi
if ! commit=$(git rev-parse --verify --quiet "refs/tags/v$version^{commit}"); then
    echo "There is no tag v$version" >&2
    exit 1
fi
if ! git merge-base --is-ancestor "$commit" "$main"; then
    echo "The commit of v$version is not part of main" >&2
    exit 1
fi
echo "$commit"
