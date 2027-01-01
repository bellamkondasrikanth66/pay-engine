#!/usr/bin/env bash
# Builds the eight images of a release, searches them for vulnerabilities and writes the bundle for a server. Used by
# the workflows "Containers" and "Release"; RELEASE_REGISTRY says where the images go. Trivy must be installed.
#
#   ./scripts/ci/build-release.sh <version>
#
# target/release/ then contains the bundle, the list of parts of each image (SBOM) and how it was built (provenance).
set -euo pipefail
cd "$(dirname "$0")/../.."
version=${1:?Which version?}
output=target/release
platforms=${RELEASE_PLATFORMS:-linux/amd64,linux/arm64}

# Nothing is packaged if a build fails or a vulnerability has to be fixed.
./scripts/release.sh build "$version" --images-only

mkdir -p "$output/scan" "$output/sbom"
while read -r name digest; do
    image=$RELEASE_REGISTRY/$name@$digest
    found=$(docker buildx imagetools inspect --raw "$image" |
        jq -r '[.manifests[].platform | select(.os != "unknown") | "\(.os)/\(.architecture)"] | sort | join(",")')
    [ "$found" = "$(tr , '\n' <<< "$platforms" | sort | paste -s -d , -)" ] || {
        echo "$name was built for \"$found\" and not for \"$platforms\"" >&2
        exit 1
    }
    docker buildx imagetools inspect "$image" --format '{{json .SBOM}}' > "$output/sbom/$name.sbom.json"
    docker buildx imagetools inspect "$image" --format '{{json .Provenance}}' > "$output/sbom/$name.provenance.json"
    jq -e --argjson wanted "$(jq -R 'split(",") | length' <<< "$platforms")" \
        'if has("SPDX") then 1 else (to_entries | map(select(.value.SPDX)) | length) end == $wanted' "$output/sbom/$name.sbom.json" > /dev/null || {
        echo "$name has no complete list of its parts" >&2
        exit 1
    }
    for platform in ${platforms//,/ }; do
        trivy image --quiet --image-src remote --insecure --platform "$platform" --ignorefile .trivyignore.yaml \
            --scanners vuln --format json --output "$output/scan/$name-${platform#*/}.json" "$image"
    done
    echo "$name: $digest for $found"
done < <(jq -r '.images | to_entries[] | "\(.key) \(.value)"' "$output/release-parts.json")

python3 scripts/ci/scan_report.py "Images of release $version" --summary "$output/scan-summary.json" "$output"/scan/*.json
./scripts/release.sh package "$version" --scan "$output/scan-summary.json"
./scripts/release.sh validate "$output/payengine-$version.tar.gz"
