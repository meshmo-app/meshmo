#!/usr/bin/env python3
"""Fail closed on unexpected upstream changes and identity/protocol drift."""
import argparse
import fnmatch
import json
from pathlib import Path
import plistlib
import re
import subprocess
import xml.etree.ElementTree as ET

# The checks below are assert statements, which Python drops with -O or PYTHONOPTIMIZE.
if not __debug__:
    raise SystemExit('verify.py must not run with -O or PYTHONOPTIMIZE: its checks would be skipped')

ANDROID_PACKAGE = 'app/src/main/java/com/bitchat/android/'
ANDROID_TESTS = 'app/src/test/kotlin/com/bitchat/android/'

# Paths, relative to the upstream repository, that a prepared tree may change or add.
# fnmatch patterns: "*" also matches "/".
ALLOWED = {
    'android': [
        'app/build.gradle.kts',
        'app/src/main/AndroidManifest.xml',
        'app/src/debug/AndroidManifest.xml',
        'app/src/debug/java/com/bitchat/android/testhook/TestHookReceiver.kt',
        ANDROID_TESTS + 'util/BrandReleasePolicyTest.kt',
        ANDROID_TESTS + 'brand/BrandConnectionStateTest.kt',
        ANDROID_TESTS + 'brand/BrandNavigationTest.kt',
        ANDROID_PACKAGE + 'ui/GeohashPickerActivity.kt',
        ANDROID_TESTS + 'mesh/BluetoothHandleLifecycleTest.kt',
        ANDROID_PACKAGE + 'mesh/BluetoothMeshService.kt',
        ANDROID_PACKAGE + 'services/MessageRouter.kt',
        ANDROID_TESTS + 'services/MessageRouterTest.kt',
        ANDROID_PACKAGE + 'mesh/BluetoothGattServerManager.kt',
        ANDROID_PACKAGE + 'mesh/BluetoothGattClientManager.kt',
        ANDROID_TESTS + 'util/ApkDownloadSourceTest.kt',
        ANDROID_TESTS + 'util/GitHubReleaseClientTest.kt',
        # Reticulum/LXMF transport (0029): Chaquopy build wiring, Python peer, ChatViewModel hooks.
        'build.gradle.kts',
        'gradle/verification-metadata.xml',
        'app/src/main/python/*',
        'app/requirements-meshmo.txt',
        ANDROID_PACKAGE + 'ui/ChatViewModel.kt',
        ANDROID_TESTS + 'services/LxmfIncomingAdmissionTest.kt',
        ANDROID_TESTS + 'brand/MeshmoLxmfChatTest.kt',
        ANDROID_TESTS + 'brand/MeshmoLxmfStoreTest.kt',
        ANDROID_TESTS + 'brand/MeshmoRadioProfileTest.kt',
        # LXMF address exchange (0030): Noise plaintext hook and raw send seam, reviewed by hash.
        ANDROID_PACKAGE + 'mesh/MessageHandler.kt',
        ANDROID_TESTS + 'brand/MeshmoLxmfExchangeTest.kt',
        # Antenna screens (0031): brand UI only; display hooks in files already listed below.
        ANDROID_TESTS + 'brand/MeshmoAntennaTest.kt',
        # Public antenna room (0032): send, composer, header and sheet hooks in files already listed.
        ANDROID_TESTS + 'brand/MeshmoRoomTest.kt',
        # Blocked people (0033): settings page and antenna conversation hooks in files already listed.
        ANDROID_TESTS + 'brand/BrandBlockedTest.kt',
        # Message requests by antenna: brand code only.
        ANDROID_TESTS + 'brand/MeshmoRequestsTest.kt',
        # Store screenshot demo (0034): debug source set only, run in the debug manifest's ":demo" process.
        'app/src/debug/java/com/bitchat/android/brand/demo/*.kt',
        'app/src/testDebug/kotlin/com/bitchat/android/brand/BrandDemoScriptTest.kt',
        # Private groups (0035 to 0038): bitchat iOS groups ported in brand code; hooks reviewed by hash
        # here and in files already listed (BluetoothMeshService, MessageHandler, ChatViewModel). The
        # screens (0038) hook into MeshPeerListSheet and MessageComponents, listed below.
        ANDROID_PACKAGE + 'mesh/PacketProcessor.kt',
        ANDROID_PACKAGE + 'model/PeerCapabilities.kt',
        ANDROID_PACKAGE + 'sync/GossipSyncManager.kt',
        ANDROID_PACKAGE + 'model/RequestSyncPacket.kt',
        ANDROID_TESTS + 'brand/MeshmoGroupProtocolTest.kt',
        ANDROID_TESTS + 'brand/MeshmoGroupsTest.kt',
        ANDROID_TESTS + 'brand/MeshmoGroupSyncTest.kt',
        ANDROID_TESTS + 'brand/BrandGroupsTest.kt',
        # Queued DMs and Wi-Fi acknowledgments (0045), reviewed by hash; MessageRouter is listed above.
        ANDROID_PACKAGE + 'mesh/MeshCore.kt',
        ANDROID_TESTS + 'brand/BrandRouterRetryTest.kt',
        # Messages to a favorite away, without Internet (0057), reviewed by hash.
        ANDROID_PACKAGE + 'nostr/NostrBackgroundEventProcessor.kt',
        ANDROID_TESTS + 'brand/BrandAwayFavoriteTest.kt',
        # Rules to accept and reports (0059): brand code, hooks in ChatScreen and MeshPeerListSheet.
        ANDROID_TESTS + 'brand/BrandReportTest.kt',
        # Read receipts can be turned off (0060): 3 conditions, reviewed by hash.
        ANDROID_PACKAGE + 'ui/MeshDelegateHandler.kt',
        ANDROID_PACKAGE + 'nostr/NostrDirectMessageHandler.kt',
        ANDROID_TESTS + 'brand/BrandReadReceiptsTest.kt',
        # The message list stays still while reading (0061): brand code and MessageComponents, listed below.
        ANDROID_TESTS + 'brand/BrandListFollowTest.kt',
        # Scrolling a private chat never closes it (0062): brand code and MeshPeerListSheet.
        ANDROID_TESTS + 'brand/BrandPullToCloseTest.kt',
        # A blocked person's chat opens to be read (0066): brand code and MeshPeerListSheet.
        ANDROID_TESTS + 'brand/BrandPersonBlockTest.kt',
        # A photo is confirmed before it leaves, a failed message can be sent again (0067), and a file
        # refused before it left keeps its bubble (0068): brand code and the chat screens.
        ANDROID_PACKAGE + 'ui/MediaSendingManager.kt',
        ANDROID_TESTS + 'brand/BrandOutgoingTest.kt',
        # A received photo stays blurred until touched (0070): brand code, ImageMessageItem and MeshPeerListSheet.
        ANDROID_TESTS + 'brand/BrandPhotoBlurTest.kt',
        # No new Bluetooth address while a phone is connected (0069), reviewed by hash.
        ANDROID_PACKAGE + 'mesh/BluetoothConnectionManager.kt',
        ANDROID_TESTS + 'brand/BrandAdvertisingTest.kt',
        # The battery question in the look of the welcome screens (0064), and the count of new messages (0065).
        ANDROID_PACKAGE + 'onboarding/BatteryOptimizationScreen.kt',
        # Replies typed in the notifications of groups and antenna messages (0048).
        ANDROID_PACKAGE + 'service/ConversationNotificationReceiver.kt',
        ANDROID_TESTS + 'brand/BrandNotificationsTest.kt',
        # The 4 color choices, and cards without the double frame of a shadow seen through them (0049).
        ANDROID_TESTS + 'brand/BrandColorChoiceTest.kt',
        # The name of a favorite starred out of range (0051): one hook in ChatViewModel, reviewed by hash.
        ANDROID_TESTS + 'brand/BrandContactNamesTest.kt',
        # Permissions Google Play restricts (0058): Bluetooth without location from Android 12.
        ANDROID_PACKAGE + 'mesh/BluetoothPermissionManager.kt',
        ANDROID_PACKAGE + 'onboarding/PermissionManager.kt',
        ANDROID_PACKAGE + 'onboarding/LocationStatusManager.kt',
        ANDROID_TESTS + 'onboarding/SystemStateManagerContractTest.kt',
        ANDROID_TESTS + 'brand/BrandPermissionsTest.kt',
        ANDROID_PACKAGE + 'onboarding/BluetoothCheckScreen.kt',
        ANDROID_PACKAGE + 'onboarding/LocationCheckScreen.kt',
        ANDROID_PACKAGE + 'onboarding/InitializingScreen.kt',
        # Other upstream sources edited by patches.
        ANDROID_PACKAGE + 'ui/theme/Theme.kt',
        ANDROID_PACKAGE + 'onboarding/PermissionExplanationScreen.kt',
        ANDROID_PACKAGE + 'util/AppConstants.kt',
        ANDROID_PACKAGE + 'ui/NotificationManager.kt',
        ANDROID_PACKAGE + 'ui/theme/ChatVisualTokens.kt',
        # Names in the rooms take shades of the logo's colours (0044).
        ANDROID_PACKAGE + 'ui/theme/PeerColors.kt',
        ANDROID_PACKAGE + 'ui/theme/Typography.kt',
        ANDROID_PACKAGE + 'ui/MessageComponents.kt',
        ANDROID_PACKAGE + 'ui/media/MediaBubbleShell.kt',
        ANDROID_PACKAGE + 'ui/ChatScreen.kt',
        ANDROID_PACKAGE + 'ui/ChatHeader.kt',
        ANDROID_PACKAGE + 'ui/MeshPeerListSheet.kt',
        # The shared sheet takes a shade colour, faded as a private chat slides out (0042).
        ANDROID_PACKAGE + 'core/ui/component/sheet/BitchatBottomSheet.kt',
        ANDROID_PACKAGE + 'ui/theme/ThemePreference.kt',
        ANDROID_PACKAGE + 'ui/CommandProcessor.kt',
        ANDROID_PACKAGE + 'ui/PrivateChatManager.kt',
        ANDROID_PACKAGE + 'ui/GeohashViewModel.kt',
        ANDROID_PACKAGE + 'ui/LocationNotesSheetPresenter.kt',
        ANDROID_PACKAGE + 'BitchatApplication.kt',
        ANDROID_PACKAGE + 'ui/VerificationSheet.kt',
        ANDROID_PACKAGE + 'ui/InputComponents.kt',
        ANDROID_PACKAGE + 'ui/media/AudioMessageItem.kt',
        ANDROID_PACKAGE + 'ui/media/ImageMessageItem.kt',
        ANDROID_PACKAGE + 'service/MeshForegroundService.kt',
        ANDROID_PACKAGE + 'util/ApkDownloadSource.kt',
        ANDROID_PACKAGE + 'util/GitHubReleaseClient.kt',
        ANDROID_PACKAGE + 'ui/SecurityVerificationSheet.kt',
        ANDROID_PACKAGE + 'ui/media/FileMessageItem.kt',
        ANDROID_PACKAGE + 'ui/media/WaveformViews.kt',
        ANDROID_PACKAGE + 'ui/media/FileSendingAnimation.kt',
        ANDROID_PACKAGE + 'ui/media/RealtimeScrollingWaveform.kt',
        ANDROID_PACKAGE + 'ui/VoiceInputComponents.kt',
        # Files added or replaced by the overlay, and the string overrides generated by brand_strings.py.
        ANDROID_PACKAGE + 'brand/*.kt',
        'app/src/main/res/drawable/ic_launcher_*.xml',
        'app/src/main/res/drawable-*/passmot_*.webp',
        'app/src/main/res/values/brand.xml',
        'app/src/main/res/values-fr/brand.xml',
        'app/src/main/res/font/brand_*.ttf',
        'app/src/debug/res/values*/strings.xml',
        'app/src/release/res/values*/strings.xml',
    ],
    'ios': [
        'bitchatTests/BrandReliabilityTests.swift',
        'bitchatTests/BrandMeshTests.swift',
        'Configs/Debug.xcconfig',
        'Configs/Release.xcconfig',
        'bitchat.xcodeproj/project.pbxproj',
        'bitchat/Info.plist',
        'bitchatShareExtension/Info.plist',
        'bitchat/BitchatApp.swift',
        'bitchat/App/AppRuntime.swift',
        'bitchat/App/AppChromeModel.swift',
        'bitchat/Utils/SystemSettings.swift',
        'bitchat/Views/ContentView.swift',
        # 1 connection per Android phone (0060), reviewed by hash.
        'bitchat/Services/BLE/BLERadioController.swift',
        'bitchatTests/BrandDuplicateLinksTests.swift',
        # Read by Brand/BrandOutgoing.swift.
        'bitchat/App/ConversationUIModel.swift',
        'bitchat/Views/Media/BlockRevealImageView.swift',
        'bitchatTests/BrandOutgoingTests.swift',
        'bitchat/ViewModels/ChatMessageFormatter.swift',
        'bitchat/Views/Components/TextMessageView.swift',
        'bitchat/Views/MessageListView.swift',
        'bitchat/Views/ContentSheetViews.swift',
        'bitchat/Views/Components/MeshEmptyStateView.swift',
        'bitchat/Views/ContentComposerView.swift',
        'bitchat/Views/Media/MediaMessageView.swift',
        'bitchat/App/PeerListModel.swift',
        'bitchat/App/PrivateConversationModels.swift',
        'bitchat/App/PrivacyScreen.swift',
        'bitchat/ViewModels/ChatViewModel.swift',
        'bitchat/Utils/Theme.swift',
        'bitchat/Services/KeychainManager.swift',
        'bitchat/Views/ContentHeaderView.swift',
        'bitchat/ViewModels/ChatViewModelBootstrapper.swift',
        'bitchat/Services/BLE/BLENoisePacketHandler.swift',
        'bitchat/Services/BLE/BLEService.swift',
        'bitchat/ViewModels/ChatPrivateConversationCoordinator.swift',
        # The name of a favorite starred out of range (0048).
        'bitchat/ViewModels/ChatPeerIdentityCoordinator.swift',
        # Messages to a favorite away leave by Bluetooth when they come near (0053).
        'bitchat/ViewModels/ChatTransportEventCoordinator.swift',
        # Blocked people screen (0033): read-only list of blocked identities, reviewed by hash.
        'bitchat/Identity/SecureIdentityStateManager.swift',
        'bitchatTests/BrandBlockedTests.swift',
        # Message requests by antenna: brand code only.
        'bitchatTests/BrandRequestsTests.swift',
        # Group state given back at the next session, groups left (0051): reviewed by hash.
        'bitchat/ViewModels/ChatGroupCoordinator.swift',
        'bitchatTests/BrandGroupSyncTests.swift',
        # Read receipts can be turned off (0054): one condition, reviewed by hash.
        'bitchat/Services/PrivateChatManager.swift',
        # Debug-only demo mode for store screenshots (0034): AppRuntime/BitchatApp hooks already listed.
        'bitchatTests/BrandDemoTests.swift',
        # Message reports and the terms of use.
        'bitchatTests/BrandReportTests.swift',
        # Hard-coded colors moved to the palette (0025).
        'bitchat/Views/BridgePeopleList.swift',
        'bitchat/Views/Components/ConnectivityStatusBanner.swift',
        'bitchat/Views/Components/DeliveryStatusView.swift',
        'bitchat/Views/Components/PanicWipeBlockedBanner.swift',
        'bitchat/Views/FingerprintView.swift',
        'bitchat/Views/GeohashPeopleList.swift',
        'bitchat/Views/GroupChatList.swift',
        'bitchat/Views/Image Viewers/ImagePreviewView.swift',
        'bitchat/Views/Media/LiveVoiceBadge.swift',
        'bitchat/Views/Media/VoiceNoteView.swift',
        'bitchat/Views/RecentChatList.swift',
        # App Group without a bitchat fallback (0001), displayed name in the catalogs (prepare_ios.py).
        'bitchatShareExtension/ShareViewController.swift',
        'bitchat/Localizable.xcstrings',
        'bitchatShareExtension/Localization/Localizable.xcstrings',
        # Files added by the overlay or by prepare_ios.py; the launch screen is patched to show the logo (0002).
        'bitchat/Brand/*',
        'bitchat/Assets.xcassets/PassmotIcon.appiconset/*',
        'bitchat/Assets.xcassets/PassmotLaunchLogo.imageset/*',
        'bitchat/LaunchScreen.storyboard',
        'bitchat/Assets.xcassets/passmot_*.imageset/*',
        'bitchat/Assets.xcassets/PassmotLogoOnForest.imageset/*',
        'bitchat.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved',
    ],
}

# Upstream permissions left out for Google Play (0058, docs/STORES.md).
ANDROID_REMOVED_PERMISSIONS = [
    'ACCESS_BACKGROUND_LOCATION',
    'FOREGROUND_SERVICE_DATA_SYNC',
    'FOREGROUND_SERVICE_LOCATION',
    'READ_MEDIA_AUDIO',
    'READ_MEDIA_IMAGES',
    'READ_MEDIA_VIDEO',
]

# Python sources Chaquopy may embed: the Meshmo peer and the placeholder modules it imports.
ANDROID_PYTHON_SOURCES = [
    '_posixshmem.py',
    'jnius/__init__.py',
    'meshmo_lxmf.py',
    'meshmo_mailbox.py',
    'meshmo_relay.py',
    'meshmo_rnode.py',
    'meshmo_room.py',
    'usb4a/__init__.py',
    'usb4a/usb.py',
    'usbserial4a/__init__.py',
]

ANDROID_PINS = 'overlay/android/requirements-meshmo.txt'
IOS_PINS = 'overlay/ios-python/requirements.txt'

IOS_CATALOGS = [
    'bitchat/Localizable.xcstrings',
    'bitchatShareExtension/Localization/Localizable.xcstrings',
]


def git(dest, *args):
    return subprocess.check_output(['git', '-C', str(dest), *args], text=True).strip()


def changed_files(dest):
    """Every path that differs from the upstream commit: modified, deleted or added."""
    modified = git(dest, 'diff', '--name-only', 'HEAD').splitlines()
    added = git(dest, 'ls-files', '--others', '--exclude-standard').splitlines()
    return sorted(set(filter(None, modified + added)))


def reticulum_pins(path):
    """Read a pip requirements file and check that it pins the expected Reticulum stack by hash."""
    pins = path.read_text()
    requirements = [
        line for line in pins.replace('\\\n', ' ').splitlines()
        if line.strip() and not line.lstrip().startswith('#')
    ]
    assert all('--hash=sha256:' in line for line in requirements), 'Every Python requirement needs a hash'
    assert any(line.startswith('rns==1.6.2 ') for line in requirements), f'Unexpected rns version: {path}'
    assert any(line.startswith('lxmf==1.3.2 ') for line in requirements), f'Unexpected LXMF version: {path}'
    return pins


def verify_android(dest, cfg):
    from prepare import ROOT
    manifest = (dest / 'app/src/main/AndroidManifest.xml').read_text()
    assert manifest.count('${applicationId}.permission.FORCE_FINISH') == 2
    assert 'android:protectionLevel="signature"' in manifest
    assert 'android:scheme="bitchat"' not in manifest
    assert '${applicationId}.fileprovider' in manifest
    for name in ANDROID_REMOVED_PERMISSIONS:
        assert f'android.permission.{name}"' not in manifest, f'Permission restricted by Google Play: {name}'
    # Bluetooth without location from Android 12, precise location up to Android 11 only.
    assert re.search(r'permission\.BLUETOOTH_SCAN"\s+android:usesPermissionFlags="neverForLocation"', manifest)
    assert re.search(r'permission\.ACCESS_FINE_LOCATION"\s+android:maxSdkVersion="30"', manifest)
    assert 'android:foregroundServiceType="connectedDevice"' in manifest
    # MainActivity remains byte-for-byte upstream.
    assert git(dest, 'diff', 'HEAD', '--', ANDROID_PACKAGE + 'MainActivity.kt') == ''

    constants = ANDROID_PACKAGE + 'util/AppConstants.kt'
    before = git(dest, 'show', 'HEAD:' + constants)
    after = (dest / constants).read_text().strip()
    for suffix in ['ACTION_FORCE_FINISH', 'permission.FORCE_FINISH']:
        after = after.replace(
            'com.bitchat.android.BuildConfig.APPLICATION_ID + ".' + suffix + '"',
            '"com.bitchat.android.' + suffix + '"',
        )
    assert before == after, 'Protocol constants changed beyond approved install identity'

    sources = (dest / ANDROID_PACKAGE / 'util/ApkDownloadSource.kt').read_text()
    assert 'val all: List<ApkDownloadSource> = emptyList()' in sources
    client = (dest / ANDROID_PACKAGE / 'util/GitHubReleaseClient.kt').read_text()
    assert client.index('if (!releasesEnabled)') < client.index('mutex.withLock')
    apk_manager = ANDROID_PACKAGE + 'util/UniversalApkManager.kt'
    assert git(dest, 'diff', 'HEAD', '--', apk_manager) == '', 'APK trust checks changed'

    build = (dest / 'app/build.gradle.kts').read_text()
    assert f'applicationId = "{cfg["ANDROID_APPLICATION_ID"]}"' in build
    assert f'versionName = "{cfg["PRODUCT_VERSION"]}"' in build
    assert f'versionCode = {cfg["PRODUCT_BUILD"]}' in build

    # Pinned Reticulum stack; Python sources stay limited to the Meshmo overlay.
    assert 'install("-r", "requirements-meshmo.txt")' in build and 'install("rns' not in build
    pins = reticulum_pins(dest / 'app/requirements-meshmo.txt')
    assert pins == (ROOT / ANDROID_PINS).read_text(), 'Python pins differ from the overlay'
    python_root = dest / 'app/src/main/python'
    python = sorted(str(f.relative_to(python_root)) for f in python_root.rglob('*') if f.is_file())
    assert python == ANDROID_PYTHON_SOURCES, f'Unexpected Python sources: {python}'

    for rel in ['app/src/debug/res', 'app/src/release/res', 'app/src/main/res']:
        for f in (dest / rel).glob('values*/strings.xml'):
            ET.parse(f)


def verify_ios(dest, cfg):
    from prepare import ROOT
    # fetch_ios_python.py installs these pins with pip --require-hashes.
    reticulum_pins(ROOT / IOS_PINS)

    # One script phase only, the Python runtime installer, which is what lets
    # Release.xcconfig turn script sandboxing off.
    from prepare_ios import PYTHON_PHASE, PYTHON_PHASE_ID
    pbx = (dest / 'bitchat.xcodeproj/project.pbxproj').read_text()
    assert pbx.count('isa = PBXShellScriptBuildPhase;') == 1 and PYTHON_PHASE in pbx, 'Unexpected Xcode script phase'
    assert pbx.count(PYTHON_PHASE_ID) == 2, 'Python phase must belong to the iOS app target only'

    for rel in ['bitchat/Info.plist', 'bitchatShareExtension/Info.plist']:
        data = plistlib.loads((dest / rel).read_bytes())
        assert data['CFBundleDisplayName'] == cfg['BRAND_NAME']
        assert data['AppGroupID'] == '$(APP_GROUP_ID)'
        if 'CFBundleURLTypes' in data:
            assert data['CFBundleURLTypes'][0]['CFBundleURLSchemes'] == [cfg['IOS_URL_SCHEME']]
            assert data.get('LSApplicationQueriesSchemes') == ['bitchat']

    release = (dest / 'Configs/Release.xcconfig').read_text()
    # L3N5LHJD5Y is upstream's Apple team.
    assert 'DEVELOPMENT_TEAM =\n' in release and 'L3N5LHJD5Y' not in release
    assert cfg['IOS_BUNDLE_ID'] in release and cfg['IOS_APP_GROUP'] in release

    for rel in ['bitchat/bitchat.entitlements', 'bitchatShareExtension/bitchatShareExtension.entitlements']:
        assert not git(dest, 'diff', 'HEAD', '--', rel), 'Upstream entitlements unexpectedly changed'
        entitlements = plistlib.loads((dest / rel).read_bytes())
        assert entitlements['com.apple.security.application-groups'] == ['$(APP_GROUP_ID)']
        assert 'keychain-access-groups' not in entitlements, 'Unreviewed shared keychain entitlement'
    assert not git(dest, 'diff', 'HEAD', '--', 'bitchat/Services/NetworkActivationService.swift')

    for rel in IOS_CATALOGS:
        before = json.loads(git(dest, 'show', 'HEAD:' + rel))
        after = json.loads((dest / rel).read_text())
        assert before['strings'].keys() == after['strings'].keys(), 'Localization keys changed'


def verify_provenance(dest, changed, required):
    """Compare the tree with the hashes recorded when it was prepared."""
    from prepare import digest
    provenance = dest.parent / 'provenance.json'
    if not provenance.exists():
        assert not required, f'Missing {provenance}: the prepared files cannot be compared with their record'
        return
    data = json.loads(provenance.read_text())
    for rel, expected in data.get('changed_sha256', {}).items():
        assert (dest / rel).is_file() and digest(dest / rel) == expected, f'Prepared source drift: {rel}'
    assert set(changed) == set(data['changed_sha256']), 'Prepared file set changed'


def verify(platform, dest, cfg, require_provenance=True):
    """Check a prepared tree. Only prepare.py, which writes provenance.json afterwards, may skip that record."""
    # prepare.py imports this module, hence the late imports.
    from prepare import ROOT
    from protocol_inventory import inventory
    lock = json.loads((ROOT / 'upstream.lock').read_text())[platform]
    assert git(dest, 'rev-parse', 'HEAD') == lock['sha'], 'Wrong upstream SHA'
    assert git(dest, 'rev-parse', f"refs/tags/{lock['tag']}^{{commit}}") == lock['sha'], 'Wrong upstream tag'

    changed = changed_files(dest)
    forbidden = [p for p in changed if not any(fnmatch.fnmatchcase(p, rule) for rule in ALLOWED[platform])]
    assert not forbidden, f'Unauthorized upstream differences: {forbidden}'
    assert not git(dest, 'diff', '--name-only', '--diff-filter=D', 'HEAD'), 'Deleted upstream source'

    # Protocol, crypto and transport sources: upstream bytes, or an edit reviewed by hash.
    inventory(platform, dest)
    if platform == 'android':
        verify_android(dest, cfg)
    else:
        verify_ios(dest, cfg)
    verify_provenance(dest, changed, require_provenance)
    print(f'{platform}: verified {len(changed)} authorized changed/added files')
    return changed


if __name__ == '__main__':
    from prepare import config
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('platform', choices=['android', 'ios'])
    parser.add_argument('source', type=Path)
    args = parser.parse_args()
    verify(args.platform, args.source.resolve(), config())
