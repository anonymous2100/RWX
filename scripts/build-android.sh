#!/usr/bin/env bash
# Build the RWX Android APK (Linux / macOS).
# Usage: scripts/build-android.sh [release|debug] [options]
#   release  assembleRelease (default; unsigned unless signing env vars are set)
#   debug    assembleDebug
# Options:
#   -c, --clean          clean the Android build directory first
#   -v, --version VER    override the project version (-Pversion=VER)
#       --no-daemon      run Gradle without the daemon
#   -s, --sdk PATH       explicit Android SDK directory
#   -h, --help           show this help
# Release signing (all four required):
#   KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RELEASES_DIR="$ROOT/releases"
TARGET="release"
CLEAN=0
VERSION=""
NO_DAEMON=0
SDK_ARG=""

copy_release() {
  local src="$1"
  [ -f "$src" ] || return 0
  mkdir -p "$RELEASES_DIR"
  cp -f "$src" "$RELEASES_DIR/"
  echo "Copied to releases: $RELEASES_DIR/$(basename "$src")"
}

usage() {
  sed -n '2,14p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

while [ $# -gt 0 ]; do
  case "$1" in
    release|debug) TARGET="$1"; shift ;;
    -c|--clean) CLEAN=1; shift ;;
    -v|--version)
      if [ $# -lt 2 ]; then echo "error: --version requires a value" >&2; exit 2; fi
      VERSION="$2"; shift 2 ;;
    --version=*) VERSION="${1#*=}"; shift ;;
    --no-daemon) NO_DAEMON=1; shift ;;
    -s|--sdk)
      if [ $# -lt 2 ]; then echo "error: --sdk requires a value" >&2; exit 2; fi
      SDK_ARG="$2"; shift 2 ;;
    --sdk=*) SDK_ARG="${1#*=}"; shift ;;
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

# --- Android SDK -----------------------------------------------------------
sdk_ok() {
  [ -n "${1:-}" ] && [ -d "$1" ] && [ -d "$1/platforms" ]
}

SDK=""
if [ -n "$SDK_ARG" ]; then
  if ! sdk_ok "$SDK_ARG"; then
    echo "error: Android SDK not found at '$SDK_ARG' (expected a directory containing 'platforms')." >&2
    exit 1
  fi
  SDK="$SDK_ARG"
elif sdk_ok "${ANDROID_HOME:-}"; then
  SDK="$ANDROID_HOME"
elif sdk_ok "${ANDROID_SDK_ROOT:-}"; then
  SDK="$ANDROID_SDK_ROOT"
elif [ -f "$ROOT/local.properties" ]; then
  line="$(grep -E '^[[:space:]]*sdk\.dir[[:space:]]*=' "$ROOT/local.properties" | tail -n 1 || true)"
  if [ -n "$line" ]; then
    val="${line#*=}"
    val="$(printf '%s' "$val" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' -e 's/\\\(.\)/\1/g')"
    if sdk_ok "$val"; then SDK="$val"; fi
  fi
fi
if [ -z "$SDK" ]; then
  for candidate in "${HOME:-}/Library/Android/sdk" "${HOME:-}/Android/Sdk" "${HOME:-}/Android/sdk" \
                   "${LOCALAPPDATA:-}/Android/Sdk" "/usr/local/lib/android/sdk"; do
    if sdk_ok "$candidate"; then SDK="$candidate"; break; fi
  done
fi
if [ -z "$SDK" ]; then
  echo "error: Android SDK not found. Set ANDROID_HOME (or ANDROID_SDK_ROOT), add sdk.dir to local.properties, or pass --sdk <path>." >&2
  exit 1
fi
export ANDROID_HOME="$SDK"
echo "Android SDK: $SDK"

# --- Release signing -------------------------------------------------------
if [ "$TARGET" = "release" ]; then
  ks_file="${KEYSTORE_FILE:-}"
  ks_pass="${KEYSTORE_PASSWORD:-}"
  ks_alias="${KEY_ALIAS:-}"
  key_pass="${KEY_PASSWORD:-}"
  if [ -n "$ks_file" ] || [ -n "$ks_pass" ] || [ -n "$ks_alias" ] || [ -n "$key_pass" ]; then
    missing=""
    [ -n "$ks_file" ] || missing="$missing KEYSTORE_FILE"
    [ -n "$ks_pass" ] || missing="$missing KEYSTORE_PASSWORD"
    [ -n "$ks_alias" ] || missing="$missing KEY_ALIAS"
    [ -n "$key_pass" ] || missing="$missing KEY_PASSWORD"
    if [ -n "$missing" ]; then
      echo "error: incomplete release signing configuration; missing:$missing" >&2
      exit 1
    fi
    if [ ! -f "$ks_file" ]; then
      echo "error: keystore file not found: $ks_file" >&2
      exit 1
    fi
    echo "Release signing: enabled (alias: $ks_alias)"
  else
    echo "Release signing: not configured (release APK will be unsigned)."
  fi
fi

# --- Run Gradle ------------------------------------------------------------
if [ "$TARGET" = "debug" ]; then TASK=":android:assembleDebug"; else TASK=":android:assembleRelease"; fi

ARGS=()
if [ "$NO_DAEMON" -eq 1 ]; then ARGS+=("--no-daemon"); fi
if [ -n "$VERSION" ]; then ARGS+=("-Pversion=$VERSION"); fi
ARGS+=("--console=plain")
if [ "$CLEAN" -eq 1 ]; then ARGS+=(":android:clean"); fi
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

APK_DIR="$ROOT/android/build/outputs/apk/$TARGET"
if [ -d "$APK_DIR" ]; then
  for apk in "$APK_DIR"/*.apk; do
    [ -f "$apk" ] || continue
    note=""
    case "$(basename "$apk")" in *unsigned*) note=" [unsigned]" ;; esac
    echo "Artifact: $apk$note ($(du -h "$apk" | cut -f1))"
    copy_release "$apk"
  done
else
  echo "No APK directory found at $APK_DIR"
fi
echo "Android task '$TARGET' finished."
