#!/usr/bin/env bash
# Targeted tests: product APK policy, wire formats, crypto transcript, QR, relay and LXMF transport.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SOURCE="${1:?Usage: test-android.sh <prepared-source-directory>}"
python3 -B "$ROOT/scripts/verify.py" android "$SOURCE"
# Same defaults as scripts/build.py.
export JAVA_HOME="${PASSMOT_JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
cd "$SOURCE"
./gradlew "-Dorg.gradle.java.home=$JAVA_HOME" --no-daemon :app:testDebugUnitTest \
  --tests 'com.bitchat.android.brand.BrandConnectionStateTest' \
  --tests 'com.bitchat.android.brand.BrandNavigationTest' \
  --tests 'com.bitchat.android.brand.MeshmoRelayTest' \
  --tests 'com.bitchat.android.brand.BrandScanTest' \
  --tests 'com.bitchat.android.brand.BrandAliasTest' \
  --tests 'com.bitchat.android.brand.BrandColorChoiceTest' \
  --tests 'com.bitchat.android.brand.BrandContactNamesTest' \
  --tests 'com.bitchat.android.brand.BrandReportTest' \
  --tests 'com.bitchat.android.util.BrandReleasePolicyTest' \
  --tests 'com.bitchat.android.util.ApkDownloadSourceTest' \
  --tests 'com.bitchat.android.util.GitHubReleaseClientTest' \
  --tests 'com.bitchat.android.util.DistributionInfoProviderTest' \
  --tests 'com.bitchat.android.protocol.BinaryProtocolTest' \
  --tests 'com.bitchat.android.contracts.PacketPayloadLimitsWireContractTest' \
  --tests 'com.bitchat.android.noise.NoiseExternalVectorTest' \
  --tests 'com.bitchat.android.services.VerificationServiceTest' \
  --tests 'com.bitchat.android.services.MessageRouterTest' \
  --tests 'com.bitchat.android.mesh.PacketRelayManagerTest' \
  --tests 'com.bitchat.android.mesh.BluetoothHandleLifecycleTest' \
  --tests 'com.bitchat.android.services.LxmfIncomingAdmissionTest' \
  --tests 'com.bitchat.android.brand.MeshmoLxmfChatTest' \
  --tests 'com.bitchat.android.brand.MeshmoLxmfStoreTest' \
  --tests 'com.bitchat.android.brand.MeshmoRadioProfileTest' \
  --tests 'com.bitchat.android.brand.MeshmoLxmfExchangeTest' \
  --tests 'com.bitchat.android.brand.MeshmoAntennaTest' \
  --tests 'com.bitchat.android.brand.MeshmoRoomTest' \
  --tests 'com.bitchat.android.brand.BrandNicknameDraftTest' \
  --tests 'com.bitchat.android.brand.BrandBlockedTest' \
  --tests 'com.bitchat.android.brand.MeshmoRequestsTest' \
  --tests 'com.bitchat.android.brand.MeshmoGroupProtocolTest' \
  --tests 'com.bitchat.android.brand.MeshmoGroupsTest' \
  --tests 'com.bitchat.android.brand.MeshmoGroupSyncTest' \
  --tests 'com.bitchat.android.brand.BrandGroupsTest' \
  --tests 'com.bitchat.android.brand.BrandDemoScriptTest' \
  --tests 'com.bitchat.android.brand.BrandNotificationsTest' \
  --tests 'com.bitchat.android.brand.BrandReadReceiptsTest' \
  --tests 'com.bitchat.android.ui.MeshDelegateHandlerStateContractTest' \
  --tests 'com.bitchat.android.brand.BrandRouterRetryTest' \
  --tests 'com.bitchat.android.brand.BrandAwayFavoriteTest' \
  --tests 'com.bitchat.android.brand.BrandPermissionsTest' \
  --tests 'com.bitchat.android.brand.BrandPersonBlockTest' \
  --tests 'com.bitchat.android.brand.BrandOutgoingTest' \
  --tests 'com.bitchat.android.brand.BrandPhotoBlurTest' \
  --tests 'com.bitchat.android.brand.BrandAdvertisingTest' \
  --tests 'com.bitchat.android.onboarding.*' \
  --tests 'com.bitchat.android.service.MeshForegroundServiceStartupTest' \
  --tests 'com.bitchat.android.brand.BrandListFollowTest' \
  --tests 'com.bitchat.android.brand.BrandPullToCloseTest' \
  --tests 'com.bitchat.android.ui.MessagesListFollowTest'
