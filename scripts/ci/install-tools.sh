#!/usr/bin/env bash
# Downloads the tools that check this repository, in the versions listed here, and nothing else. A file with
# another checksum is not used. Used by the workflows; on a Mac or Linux computer it works as well.
#
#   ./scripts/ci/install-tools.sh <folder> <tool>...
set -euo pipefail

fail() {
    echo "$*" >&2
    exit 1
}

case "$(uname -s) $(uname -m)" in
    "Linux x86_64") platform=linux-amd64 ;;
    "Linux aarch64") platform=linux-arm64 ;;
    "Darwin arm64") platform=mac-arm64 ;;
    *) fail "There are no checksums for $(uname -s) $(uname -m)" ;;
esac

# tool, platform, checksum, address
list() {
    local github=https://github.com
    cat <<LIST
actionlint linux-amd64 8aca8db96f1b94770f1b0d72b6dddcb1ebb8123cb3712530b08cc387b349a3d8 $github/rhysd/actionlint/releases/download/v1.7.12/actionlint_1.7.12_linux_amd64.tar.gz
actionlint linux-arm64 325e971b6ba9bfa504672e29be93c24981eeb1c07576d730e9f7c8805afff0c6 $github/rhysd/actionlint/releases/download/v1.7.12/actionlint_1.7.12_linux_arm64.tar.gz
actionlint mac-arm64 aba9ced2dee8d27fecca3dc7feb1a7f9a52caefa1eb46f3271ea66b6e0e6953f $github/rhysd/actionlint/releases/download/v1.7.12/actionlint_1.7.12_darwin_arm64.tar.gz
shellcheck linux-amd64 28827970d4166f58329182a0593f506ea54b40e34f18414ff43392baff9dc754 $github/koalaman/shellcheck/releases/download/v0.12.0/shellcheck-v0.12.0.linux.x86_64.tar.xz
shellcheck linux-arm64 ce1d8583a588c1065afc6808ee2d80746d463228323281e625300b3c5df35491 $github/koalaman/shellcheck/releases/download/v0.12.0/shellcheck-v0.12.0.linux.aarch64.tar.xz
shellcheck mac-arm64 4ea9ce683eb2a3350fb87940161b0c2c15e5d98dff3f410860401c9c9664c11a $github/koalaman/shellcheck/releases/download/v0.12.0/shellcheck-v0.12.0.darwin.aarch64.tar.xz
zizmor linux-amd64 00033f081cb32597a3b65c1eb127d463fa2ea3a568ff3f0c0a0b7eeb4c0fed50 $github/zizmorcore/zizmor/releases/download/v1.34.0/zizmor-x86_64-unknown-linux-gnu.tar.gz
zizmor linux-arm64 c150b694fae62a0e7f543dfac0ddb3d2662a2016d3948e5fb7c15ac28212f75f $github/zizmorcore/zizmor/releases/download/v1.34.0/zizmor-aarch64-unknown-linux-gnu.tar.gz
zizmor mac-arm64 11900d0d5422481b8991367e94ae4951f351060948e3ba8cd5d7436c6bc8ae0d $github/zizmorcore/zizmor/releases/download/v1.34.0/zizmor-aarch64-apple-darwin.tar.gz
gitleaks linux-amd64 551f6fc83ea457d62a0d98237cbad105af8d557003051f41f3e7ca7b3f2470eb $github/gitleaks/gitleaks/releases/download/v8.30.1/gitleaks_8.30.1_linux_x64.tar.gz
gitleaks linux-arm64 e4a487ee7ccd7d3a7f7ec08657610aa3606637dab924210b3aee62570fb4b080 $github/gitleaks/gitleaks/releases/download/v8.30.1/gitleaks_8.30.1_linux_arm64.tar.gz
gitleaks mac-arm64 b40ab0ae55c505963e365f271a8d3846efbc170aa17f2607f13df610a9aeb6a5 $github/gitleaks/gitleaks/releases/download/v8.30.1/gitleaks_8.30.1_darwin_arm64.tar.gz
trivy linux-amd64 c9504e6ff8184b91e8e7266c84ad8538f76347f1e5488e07cb083855883cd9a6 $github/aquasecurity/trivy/releases/download/v0.77.0/trivy_0.77.0_Linux-64bit.tar.gz
trivy linux-arm64 fd74c0251b136a68532f1cdbe38c3a52c2da1b4f11b0b81f643babfbc36ca595 $github/aquasecurity/trivy/releases/download/v0.77.0/trivy_0.77.0_Linux-ARM64.tar.gz
trivy mac-arm64 83a0ed9b360e31c07b9bdfed3dadea01136f83fbe3b7f6f57112b2aa033783c5 $github/aquasecurity/trivy/releases/download/v0.77.0/trivy_0.77.0_macOS-ARM64.tar.gz
LIST
}

[ $# -ge 2 ] || fail "$(sed -n '5p' "$0" | sed 's/^# *//')"
folder=$1
shift
mkdir -p "$folder"
work=$(mktemp -d)
trap 'rm -r "$work"' EXIT
for tool in "$@"; do
    line=$(list | grep "^$tool $platform ") || fail "$tool is not in the list for $platform"
    read -r _ _ expected address <<< "$line"
    archive=$work/$(basename "$address")
    curl --fail --silent --show-error --location --retry 3 --output "$archive" "$address"
    actual=$(openssl dgst -sha256 -r "$archive" | cut -d ' ' -f 1)
    [ "$actual" = "$expected" ] || fail "$address has the checksum $actual and not $expected"
    mkdir "$work/$tool"
    tar -xf "$archive" -C "$work/$tool"
    install -m 755 "$(find "$work/$tool" -type f -name "$tool" | head -1)" "$folder/$tool"
    echo "$tool is ready"
done
