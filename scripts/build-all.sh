#!/usr/bin/env bash
# Build desktop (default: jar) and Android (default: release) in one go.
# Usage: scripts/build-all.sh [--desktop dist|jar|compile|test|skip]
#                             [--android release|debug|skip] [options]
# Options:
#   -c, --clean          clean build directories first
#   -v, --version VER    override the project version (-Pversion=VER)
#       --no-daemon      run Gradle without the daemon
#   -s, --sdk PATH       explicit Android SDK directory
#   -h, --help           show this help
set -o pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DESKTOP="jar"
ANDROID="release"
CLEAN_ARGS=()
VERSION_ARGS=()
DAEMON_ARGS=()
SDK_ARGS=()

usage() {
  sed -n '2,10p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

while [ $# -gt 0 ]; do
  case "$1" in
    --desktop)
      if [ $# -lt 2 ]; then echo "error: --desktop requires a value" >&2; exit 2; fi
      DESKTOP="$2"; shift 2 ;;
    --desktop=*) DESKTOP="${1#*=}"; shift ;;
    --android)
      if [ $# -lt 2 ]; then echo "error: --android requires a value" >&2; exit 2; fi
      ANDROID="$2"; shift 2 ;;
    --android=*) ANDROID="${1#*=}"; shift ;;
    -c|--clean) CLEAN_ARGS=(--clean); shift ;;
    -v|--version)
      if [ $# -lt 2 ]; then echo "error: --version requires a value" >&2; exit 2; fi
      VERSION_ARGS=(--version "$2"); shift 2 ;;
    --version=*) VERSION_ARGS=(--version "${1#*=}"); shift ;;
    --no-daemon) DAEMON_ARGS=(--no-daemon); shift ;;
    -s|--sdk)
      if [ $# -lt 2 ]; then echo "error: --sdk requires a value" >&2; exit 2; fi
      SDK_ARGS=(--sdk "$2"); shift 2 ;;
    --sdk=*) SDK_ARGS=(--sdk "${1#*=}"); shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "error: unknown argument: $1" >&2; echo "Run with --help for usage." >&2; exit 2 ;;
  esac
done

case "$DESKTOP" in
  dist|jar|compile|test|skip) ;;
  *) echo "error: invalid --desktop value: $DESKTOP (expected dist, jar, compile, test or skip)" >&2; exit 2 ;;
esac
case "$ANDROID" in
  release|debug|skip) ;;
  *) echo "error: invalid --android value: $ANDROID (expected release, debug or skip)" >&2; exit 2 ;;
esac

STATUS=0

if [ "$DESKTOP" != "skip" ]; then
  echo
  echo "########## Desktop: $DESKTOP ##########"
  if ! bash "$SCRIPT_DIR/build-desktop.sh" "$DESKTOP" ${CLEAN_ARGS[@]+"${CLEAN_ARGS[@]}"} ${VERSION_ARGS[@]+"${VERSION_ARGS[@]}"} ${DAEMON_ARGS[@]+"${DAEMON_ARGS[@]}"}; then
    echo "Desktop build FAILED" >&2
    STATUS=1
  fi
fi

if [ "$ANDROID" != "skip" ]; then
  echo
  echo "########## Android: $ANDROID ##########"
  if ! bash "$SCRIPT_DIR/build-android.sh" "$ANDROID" ${CLEAN_ARGS[@]+"${CLEAN_ARGS[@]}"} ${VERSION_ARGS[@]+"${VERSION_ARGS[@]}"} ${DAEMON_ARGS[@]+"${DAEMON_ARGS[@]}"} ${SDK_ARGS[@]+"${SDK_ARGS[@]}"}; then
    echo "Android build FAILED" >&2
    STATUS=1
  fi
fi

if [ "$STATUS" -ne 0 ]; then
  exit "$STATUS"
fi
echo
echo "All requested builds finished."
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
if [ -d "$ROOT_DIR/releases" ]; then
  echo "Releases directory: $ROOT_DIR/releases"
fi
