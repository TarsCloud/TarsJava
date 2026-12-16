#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
lib="${TARSJAVA_LIB:-$here/../../examples/tars-native-server/build/install/tars-native-server/lib}"
: "${TARSC_EXECUTABLE:?Set the absolute path to the unified tarsc}"
: "${KOTLIN_HOME:?Set KOTLIN_HOME to a Kotlin distribution or the Gradle 8.14.9 home}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
"$TARSC_EXECUTABLE" --kotlin_out="package_prefix=example.:$tmp/src" "$here/hello.tars"
cp=""
for jar in "$lib"/tars-*.jar "$KOTLIN_HOME"/lib/kotlin-stdlib*.jar; do
    [[ -f "$jar" ]] || { echo "Missing jar: $jar" >&2; exit 1; }
    cp="${cp:+$cp:}$jar"
done
"${KOTLIN_JAVA:-${JAVA_BIN:-java}}" -cp "$KOTLIN_HOME/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 21 -classpath "$cp" \
    -d "$tmp/classes" "$tmp/src" "$here/HelloSmoke.kt"
"${JAVA_BIN:-java}" -cp "$tmp/classes:$lib/*:$cp" HelloSmokeKt
