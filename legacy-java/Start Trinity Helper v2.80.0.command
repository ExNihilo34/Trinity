#!/bin/sh
# Standalone Mac worker. Only use an installed Java runtime. Nothing is installed or copied.
set -u
cd -P "$(/usr/bin/dirname "$0")" || exit 1
jar=Trinity-v2.80.0.jar
classpath="$jar:lib/*"
if [ ! -f "$jar" ] || [ ! -f "lib/gson-2.11.0.jar" ]; then
    echo "Keep $jar and its lib folder next to the launcher." >&2
    exit 1
fi

java_bin=
try_home() {
    [ -z "$java_bin" ] && [ -n "$1" ] && [ -x "$1/bin/java" ] || return 0
    if "$1/bin/java" -cp "$classpath" trinity.MacHelper --check-runtime >/dev/null 2>&1; then
        java_bin="$1/bin/java"
    fi
}
if [ -n "${TRINITY_JAVA_HOME:-}" ]; then
    try_home "$TRINITY_JAVA_HOME"
else
    # Check Java 8 first, then Apple Silicon 21 or 17. -F avoids silently choosing a different version.
    if [ -x /usr/libexec/java_home ]; then
        for version in 1.8 21 17; do
            try_home "$(/usr/libexec/java_home -F -v "$version" 2>/dev/null)"
            [ -n "$java_bin" ] && break
        done
    fi
    try_home "${JAVA_HOME:-}"
    if [ -z "$java_bin" ] && [ -x /usr/libexec/java_home ]; then
        try_home "$(/usr/libexec/java_home 2>/dev/null)"
    fi
fi
if [ -z "$java_bin" ]; then
    echo "No compatible 64-bit Java runtime found. See MAC-HELPER.md." >&2
    exit 2
fi
exec "$java_bin" -Xmx1g -Dfile.encoding=UTF-8 "-Dapple.awt.application.name=Trinity Helper" \
    -cp "$classpath" trinity.MacHelper "$@"
