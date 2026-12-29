#!/usr/bin/env bash
# Tests use the simulator's test network; no radio or phone installation is implied.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SOURCE="${1:?Usage: test-ios.sh <prepared-source-directory> <simulator-id>}"
SIMULATOR="${2:?Supply an existing iOS simulator identifier}"
python3 -B "$ROOT/scripts/verify.py" ios "$SOURCE"
SOURCE="$(cd "$SOURCE" && pwd)"
BASE="$(dirname "$SOURCE")"
cd "$SOURCE"
# Project, scheme, DerivedData and SourcePackages folders as in scripts/build.py (simulator, Debug).
xcodebuild -project bitchat.xcodeproj -scheme 'bitchat (iOS)' \
  -configuration Debug -sdk iphonesimulator -destination "platform=iOS Simulator,id=$SIMULATOR" \
  -derivedDataPath "$BASE/DerivedData-simulator-debug" \
  -clonedSourcePackagesDirPath "$BASE/SourcePackages" \
  -disableAutomaticPackageResolution -onlyUsePackageVersionsFromResolvedFile -skipPackageUpdates \
  -parallel-testing-enabled NO \
  -only-testing:bitchatTests_iOS/BrandReliabilityTests \
  -only-testing:bitchatTests_iOS/BrandMeshTests \
  -only-testing:bitchatTests_iOS/ChatPeerIdentityCoordinatorContextTests \
  -only-testing:bitchatTests_iOS/BrandMeshRuntimeTests \
  -only-testing:bitchatTests_iOS/BrandMeshLoopbackTests \
  -only-testing:bitchatTests_iOS/BrandRoomLoopbackTests \
  -only-testing:bitchatTests_iOS/BrandLXMFExchangeTests \
  -only-testing:bitchatTests_iOS/BrandAntennaTests \
  -only-testing:bitchatTests_iOS/BrandRoomTests \
  -only-testing:bitchatTests_iOS/BrandNicknameDraftTests \
  -only-testing:bitchatTests_iOS/BrandBlockedTests \
  -only-testing:bitchatTests_iOS/BrandRequestsTests \
  -only-testing:bitchatTests_iOS/BrandGroupSyncTests \
  -only-testing:bitchatTests_iOS/ChatGroupCoordinatorContextTests \
  -only-testing:bitchatTests_iOS/GroupStoreTests \
  -only-testing:bitchatTests_iOS/GroupProtocolTests \
  -only-testing:bitchatTests_iOS/BrandDemoTests \
  -only-testing:bitchatTests_iOS/BrandReportTests \
  -only-testing:bitchatTests_iOS/BrandOutgoingTests \
  -only-testing:bitchatTests_iOS/BrandDuplicateLinksTests \
  -only-testing:bitchatTests_iOS/BrandRelayTests \
  -only-testing:bitchatTests_iOS/PacketsTests \
  -only-testing:bitchatTests_iOS/PacketPayloadCapInteropTests \
  -only-testing:bitchatTests_iOS/NoiseProtocolTests \
  -only-testing:bitchatTests_iOS/VerificationServiceTests \
  -only-testing:bitchatTests_iOS/NostrProtocolTests \
  CODE_SIGNING_ALLOWED=YES CODE_SIGNING_REQUIRED=YES CODE_SIGN_IDENTITY=- DEVELOPMENT_TEAM= test
