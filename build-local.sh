#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
if java17=$(/usr/libexec/java_home -v 17 2>/dev/null); then
    export JAVA_HOME="$java17"
elif command -v brew >/dev/null; then
    export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
fi
if [[ -z "${JAVA_HOME:-}" || ! -x "$JAVA_HOME/bin/java" ]] ||
   ! "$JAVA_HOME/bin/java" -version 2>&1 | grep -q 'version "17[.]'; then
    printf '%s\n' 'Липсва JDK 17. Инсталирайте го с brew install openjdk@17.' >&2
    exit 1
fi
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
if [[ ! -d "$ANDROID_HOME/platforms" ]]; then
    printf '%s\n' 'Липсва Android SDK. Инсталирайте го през Android Studio.' >&2
    exit 1
fi
if (( $# == 0 )); then
    set -- lint testDebugUnitTest assembleDebug
fi
exec ./gradlew "$@"
