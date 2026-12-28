#!/usr/bin/env bash
# Build, test or run the RWX desktop app (Linux / macOS).
# Usage: scripts/build-desktop.sh [dist|jar|compile|test|run] [options]
#   dist     packageDistributionForCurrentOS (default)
#   jar      packageUberJarForCurrentOS
#   compile  compile desktop sources only (:desktop:classes)
#   test     run desktop tests (:desktop:test)
#   run      launch the desktop app (:desktop:run)
# Options:
#   -c, --clean          clean the desktop build directory first
#   -v, --version VER    override the project version (-Pversion=VER)
#       --no-daemon      run Gradle without the daemon
#   -h, --help           show this help
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RELEASES_DIR="$ROOT/releases"
TARGET="dist"
CLEAN=0
VERSION=""
NO_DAEMON=0

copy_release() {
  local src="$1"
  [ -f "$src" ] || return 0
  mkdir -p "$RELEASES_DIR"
  cp -f "$src" "$RELEASES_DIR/"
  echo "Copied to releases: $RELEASES_DIR/$(basename "$src")"
}

usage() {
  sed -n '2,13p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

while [ $# -gt 0 ]; do
  case "$1" in
    dist|jar|compile|test|run) TARGET="$1"; shift ;;
    -c|--clean) CLEAN=1; shift ;;
    -v|--version)
      if [ $# -lt 2 ]; then echo "error: --version requires a value" >&2; exit 2; fi
      VERSION="$2"; shift 2 ;;
    --version=*) VERSION="${1#*=}"; shift ;;
    --no-daemon) NO_DAEMON=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "error: unknown argument: $1" >&2; echo "Run with --help for usage." >&2; exit 2 ;;
  esac
done

# --- JDK check -------------------------------------------------------------
JAVA_BIN=""
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA_BIN="$JAVA_HOME/bin/java"
elif command -v java >/dev/null 2>&1; then
  JAVA_BIN="$(command -v java)"
fi
if [ -z "$JAVA_BIN" ]; then
  echo "error: Java 25 not found. Install JDK 25 and set JAVA_HOME, or add java to PATH." >&2
  exit 1
fi
JAVA_LINE="$("$JAVA_BIN" -version 2>&1 | head -n 1)"
JAVA_MAJOR="$(printf '%s\n' "$JAVA_LINE" | sed -n 's/.*version "\([0-9][0-9]*\).*/\1/p')"
if [ -z "$JAVA_MAJOR" ]; then
  echo "error: could not determine Java version from: $JAVA_LINE" >&2
  exit 1
fi
if [ "$JAVA_MAJOR" -ne 25 ]; then
  echo "error: Java 25 is required, but $JAVA_BIN reports Java $JAVA_MAJOR." >&2
  exit 1
fi
echo "Java: $JAVA_MAJOR ($JAVA_BIN)"

case "$TARGET" in
  dist) TASK=":desktop:packageDistributionForCurrentOS" ;;
  jar) TASK=":desktop:packageUberJarForCurrentOS" ;;
  compile) TASK=":desktop:classes" ;;
  test) TASK=":desktop:test" ;;
  run) TASK=":desktop:run" ;;
esac

ARGS=()
if [ "$NO_DAEMON" -eq 1 ]; then ARGS+=("--no-daemon"); fi
if [ -n "$VERSION" ]; then ARGS+=("-Pversion=$VERSION"); fi
ARGS+=("--console=plain")
if [ "$CLEAN" -eq 1 ]; then ARGS+=(":desktop:clean"); fi
ARGS+=("$TASK")

GRADLEW="$ROOT/gradlew"
if [ ! -f "$GRADLEW" ]; then
  echo "error: gradlew not found at $GRADLEW" >&2
  exit 1
fi
chmod +x "$GRADLEW" 2>/dev/null || true

echo
echo "==> Running: ./gradlew ${ARGS[*]}"
cd "$ROOT"
"$GRADLEW" "${ARGS[@]}"
echo "Desktop task '$TARGET' finished."

if [ "$TARGET" = "jar" ]; then
  JAR_DIR="$ROOT/desktop/build/compose/jars"
  if [ -d "$JAR_DIR" ]; then
    JAR="$(ls -t "$JAR_DIR"/*.jar 2>/dev/null | head -n 1 || true)"
    if [ -n "$JAR" ]; then
      ls -lh "$JAR"
      copy_release "$JAR"
    fi
  fi
elif [ "$TARGET" = "dist" ]; then
  BIN_DIR="$ROOT/desktop/build/compose/binaries"
  echo "Artifacts directory: $BIN_DIR"
  if [ -d "$BIN_DIR" ]; then
    find "$BIN_DIR" -type f \( -iname '*.exe' -o -iname '*.msi' -o -iname '*.dmg' -o -iname '*.deb' -o -iname '*.rpm' -o -iname '*.AppImage' \) \
      -not -path "$BIN_DIR/main/app/*" -print0 2>/dev/null |
      while IFS= read -r -d '' f; do
        ls -lh "$f"
        copy_release "$f"
      done
  fi
fi
