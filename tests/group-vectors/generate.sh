#!/usr/bin/env bash
# Prints the private group test vectors used by overlay/android/test/brand/MeshmoGroupProtocolTest.kt.
# They come from bitchat iOS's own GroupProtocol.swift, compiled unmodified with main.swift.
# Ed25519 signatures and the message nonce are random on iOS: each run prints other values for
# them, all equally valid. The Kotlin tests keep the values of one run.
#
# Usage: generate.sh <bitchat iOS clone at the commit of upstream.lock>
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
SOURCE="${1:?Usage: generate.sh <bitchat iOS clone at the commit of upstream.lock>}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
git -C "$SOURCE" archive HEAD localPackages/BitFoundation localPackages/BitLogger \
  bitchat/Services/Groups/GroupProtocol.swift | tar -x -C "$WORK"
mkdir -p "$WORK/gen/Sources/GroupVectors"
cp "$HERE/Package.swift" "$WORK/gen/"
cp "$HERE/main.swift" "$WORK/bitchat/Services/Groups/GroupProtocol.swift" "$WORK/gen/Sources/GroupVectors/"
swift run --package-path "$WORK/gen" -c release GroupVectors
