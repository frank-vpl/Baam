#!/usr/bin/env bash
set -euo pipefail
baam_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
baam_version=${1:-0.1.0}
mkdir -p "$baam_root/dist/bin"
cd "$baam_root/server"
for baam_arch in amd64 arm64; do
 CGO_ENABLED=0 GOOS=linux GOARCH="$baam_arch" go build -buildvcs=false -trimpath -ldflags="-s -w -X main.version=$baam_version" -o "$baam_root/dist/bin/baam-linux-$baam_arch" ./cmd/baam
done
baam_bundle="$baam_root/dist/baam-$baam_version-offline"
mkdir -p "$baam_bundle"
cp -r "$baam_root/dist/bin" "$baam_root/deploy" "$baam_root/scripts" "$baam_root/docs" "$baam_root/LICENSE" "$baam_root/THIRD_PARTY" "$baam_bundle/"
cd "$baam_bundle"
find bin deploy scripts docs THIRD_PARTY -type f -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS
cd ..
tar -czf "baam-$baam_version-offline-linux.tar.gz" "baam-$baam_version-offline"
printf 'Release: %s/dist/baam-%s-offline-linux.tar.gz\n' "$baam_root" "$baam_version"
