#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

if [[ -z "${JAVA_HOME:-}" ]]; then
  if [[ -n "${GRAALVM_HOME:-}" && -d "${GRAALVM_HOME}" ]]; then
    export JAVA_HOME="${GRAALVM_HOME}"
  elif [[ -d "/Library/Java/JavaVirtualMachines/microsoft-21.jdk/Contents/Home" ]]; then
    export JAVA_HOME="/Library/Java/JavaVirtualMachines/microsoft-21.jdk/Contents/Home"
  fi
fi

cd "${REPO_ROOT}"
exec ./gradlew :interop:test --rerun-tasks --info --no-daemon "$@"
