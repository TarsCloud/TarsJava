#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${ANDROID_TARSC:?Set ANDROID_TARSC to an absolute tarsc path}"
if (( $# > 0 )) && [[ -z "${TARS_ANDROID_SERIAL:-}" ]]; then
    echo "Extra server ports require TARS_ANDROID_SERIAL" >&2
    exit 2
fi
tmp=$(mktemp -d)
pid=
remote=
cleanup() {
    if [[ -n "$remote" ]]; then adb -s "$TARS_ANDROID_SERIAL" shell rm -f "$remote" || true; fi
    if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" || true; fi
    rm -rf "$tmp"
}
trap cleanup EXIT
./gradlew :tars-android:jar :tars-codec:jar :interop:installDist
version=$(sed -n 's/^tars = "\(.*\)"$/\1/p' gradle/libs.versions.toml)
codec="tars-codec/build/libs/tars-codec-$version.jar"
client="tars-android/build/libs/tars-android-$version.jar"
"$ANDROID_TARSC" --compat=tars2android --client --dir="$tmp/gen" interop/idl/interop.tars
javac --release 8 -encoding UTF-8 -cp "$codec:$client" -d "$tmp/classes" "$tmp"/gen/prx/InteropApp/*.java interop/android/AndroidRpcSmoke.java
java -cp 'interop/build/install/interop/lib/*' com.qq.tars.interop.InteropJavaServer 127.0.0.1:0 >"$tmp/server.log" 2>&1 &
pid=$!
for i in {1..150}; do
    grep -q '^READY ' "$tmp/server.log" && break
    kill -0 "$pid" 2>/dev/null || break
    sleep .1
done
port=$(sed -n 's/^READY 127\.0\.0\.1:\([0-9]*\)$/\1/p' "$tmp/server.log")
if [[ -z "$port" ]]; then cat "$tmp/server.log"; exit 1; fi
java -cp "$tmp/classes:$codec:$client" AndroidRpcSmoke 127.0.0.1 "$port" || { tail -60 "$tmp/server.log"; exit 1; }
if [[ -n "${TARS_ANDROID_SERIAL:-}" ]]; then
    : "${ANDROID_JAR:?Set ANDROID_JAR to an Android SDK platform android.jar}"
    jar cf "$tmp/probe.jar" -C "$tmp/classes" .
    d8 --min-api 21 --lib "$ANDROID_JAR" --output "$tmp/dex.jar" "$tmp/probe.jar" "$codec" "$client"
    remote="/data/local/tmp/tars-rpc-$$.jar"
    adb -s "$TARS_ANDROID_SERIAL" push "$tmp/dex.jar" "$remote"
    adb -s "$TARS_ANDROID_SERIAL" shell chmod 444 "$remote"
    # Additional ports must serve the same test IDL on the emulator host.
    for target in "$port" "$@"; do
        [[ "$target" =~ ^[0-9]{1,5}$ ]] && (( 10#$target > 0 && 10#$target <= 65535 )) || exit 2
        echo "Testing ART -> 10.0.2.2:$target"
        adb -s "$TARS_ANDROID_SERIAL" shell CLASSPATH="$remote" app_process / AndroidRpcSmoke 10.0.2.2 "$target"
    done
fi
