#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# debug: installable test APKs. release: the bundle for Google Play, signed with the upload key.
case "${1:-debug}" in
  debug) extra=() ;;
  release) extra=(--android-release) ;;
  # Options without a mode: debug.
  -*) extra=(); set -- debug "$@" ;;
  *) echo 'Usage: build-android.sh [debug|release] [build.py options]' >&2; exit 2 ;;
esac
shift "$(( $# > 0 ? 1 : 0 ))"
exec python3 "$ROOT/scripts/build.py" android ${extra[@]+"${extra[@]}"} "$@"
