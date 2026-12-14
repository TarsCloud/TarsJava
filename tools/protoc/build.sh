#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT_BASE="${1:-${SCRIPT_DIR}/../tars-maven-plugin/src/main/resources/bin}"

TARGETS=(
  "darwin arm64 tarsc"
  "darwin amd64 tarsc"
  "linux amd64 tarsc"
  "linux arm64 tarsc"
  "windows amd64 tarsc.exe"
)

cd "${SCRIPT_DIR}"

for target in "${TARGETS[@]}"; do
  read -r goos goarch binname <<< "${target}"
  out_dir="${OUT_BASE}/${goos}-${goarch}"
  mkdir -p "${out_dir}"
  echo "Building tarsc for ${goos}/${goarch} -> ${out_dir}/${binname}"
  CGO_ENABLED=0 GOOS="${goos}" GOARCH="${goarch}" \
    go build -trimpath -ldflags="-s -w" -o "${out_dir}/${binname}" ./cmd/tarsc
done

echo "Done building all tarsc binaries:"
ls -lh "${OUT_BASE}"/*/*
