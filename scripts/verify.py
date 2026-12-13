#!/usr/bin/env python3
"""Fail closed on unexpected upstream changes and identity/protocol drift."""
import argparse
import fnmatch
import json
from pathlib import Path
import plistlib
import subprocess
import xml.etree.ElementTree as ET

ANDROID_PACKAGE='app/src/main/java/com/bitchat/android/'
ALLOWED={
 'android': [
    'app/build.gradle.kts','app/src/main/AndroidManifest.xml',
    'app/src/debug/AndroidManifest.xml','app/src/debug/java/com/bitchat/android/testhook/TestHookReceiver.kt',
    'app/src/test/kotlin/com/bitchat/android/util/BrandReleasePolicyTest.kt',
    'app/src/test/kotlin/com/bitchat/android/brand/BrandConnectionStateTest.kt',
    'app/src/test/kotlin/com/bitchat/android/brand/BrandNavigationTest.kt',
    ANDROID_PACKAGE+'ui/GeohashPickerActivity.kt',
    'app/src/test/kotlin/com/bitchat/android/mesh/BluetoothHandleLifecycleTest.kt',
    ANDROID_PACKAGE+'mesh/BluetoothMeshService.kt',
    ANDROID_PACKAGE+'services/MessageRouter.kt',
    'app/src/test/kotlin/com/bitchat/android/services/MessageRouterTest.kt',
    ANDROID_PACKAGE+'mesh/BluetoothGattServerManager.kt',
    ANDROID_PACKAGE+'mesh/BluetoothGattClientManager.kt',
    'app/src/test/kotlin/com/bitchat/android/util/ApkDownloadSourceTest.kt',
    'app/src/test/kotlin/com/bitchat/android/util/GitHubReleaseClientTest.kt',
    # Reticulum/LXMF transport (0029): Chaquopy build wiring, Python peer, ChatViewModel hooks.
    'build.gradle.kts','gradle/verification-metadata.xml','app/src/main/python/*','app/requirements-meshmo.txt',
    ANDROID_PACKAGE+'ui/ChatViewModel.kt',
    'app/src/test/kotlin/com/bitchat/android/services/LxmfIncomingAdmissionTest.kt',
    'app/src/test/kotlin/com/bitchat/android/brand/MeshmoLxmfStoreTest.kt',
    'app/src/test/kotlin/com/bitchat/android/brand/MeshmoRadioProfileTest.kt',
    # LXMF address exchange (0030): Noise plaintext hook and raw send seam, reviewed by hash.
    ANDROID_PACKAGE+'mesh/MessageHandler.kt',
    'app/src/test/kotlin/com/bitchat/android/brand/MeshmoLxmfExchangeTest.kt',
    # Antenna screens (0031): brand UI only; display hooks in files already listed below.
    'app/src/test/kotlin/com/bitchat/android/brand/MeshmoAntennaTest.kt',
    # Public antenna room (0032): send, composer, header and sheet hooks in files already listed.
    'app/src/test/kotlin/com/bitchat/android/brand/MeshmoRoomTest.kt',
    # Blocked people (0033): settings page and antenna conversation hooks in files already listed.
    'app/src/test/kotlin/com/bitchat/android/brand/BrandBlockedTest.kt',
    # Store screenshot demo (0034): debug source set only, run in the debug manifest's ":demo" process.
    'app/src/debug/java/com/bitchat/android/brand/demo/*.kt',
    'app/src/testDebug/kotlin/com/bitchat/android/brand/BrandDemoScriptTest.kt',
    *[ANDROID_PACKAGE+p for p in ['ui/theme/Theme.kt','onboarding/PermissionExplanationScreen.kt',
       'util/AppConstants.kt','ui/NotificationManager.kt','ui/theme/ChatVisualTokens.kt','ui/theme/Typography.kt','ui/MessageComponents.kt','ui/media/MediaBubbleShell.kt','core/ui/component/button/BitChatBrandButton.kt','ui/ChatScreen.kt','ui/AboutSections.kt','ui/ChatHeader.kt','ui/MeshPeerListSheet.kt','ui/theme/ThemePreference.kt','ui/CommandProcessor.kt','ui/PrivateChatManager.kt','ui/GeohashViewModel.kt','ui/AboutSheet.kt','ui/LocationNotesSheetPresenter.kt','BitchatApplication.kt','ui/VerificationSheet.kt','ui/InputComponents.kt','ui/media/AudioMessageItem.kt','service/MeshForegroundService.kt','util/ApkDownloadSource.kt','util/GitHubReleaseClient.kt','ui/SecurityVerificationSheet.kt','ui/media/FileMessageItem.kt','ui/media/WaveformViews.kt','ui/media/FileSendingAnimation.kt','ui/media/RealtimeScrollingWaveform.kt','ui/VoiceInputComponents.kt']],
    ANDROID_PACKAGE+'brand/*.kt',
    'app/src/main/res/drawable/ic_launcher_*.xml','app/src/main/res/drawable-*/passmot_*.webp','app/src/main/res/values/brand.xml','app/src/main/res/values-fr/brand.xml','app/src/main/res/font/brand_*.ttf',
    'app/src/debug/res/values*/strings.xml','app/src/release/res/values*/strings.xml'],
 'ios': [
    'bitchatTests/BrandReliabilityTests.swift','bitchatTests/BrandMeshTests.swift',
    'Configs/Debug.xcconfig','Configs/Release.xcconfig','bitchat.xcodeproj/project.pbxproj',
    'bitchat/Info.plist','bitchatShareExtension/Info.plist',
    'bitchat/BitchatApp.swift','bitchat/App/AppRuntime.swift','bitchat/Views/ContentView.swift','bitchat/ViewModels/ChatMessageFormatter.swift','bitchat/Views/Components/TextMessageView.swift','bitchat/Views/MessageListView.swift','bitchat/Views/ContentSheetViews.swift','bitchat/Views/Components/MeshEmptyStateView.swift','bitchat/Views/ContentComposerView.swift','bitchat/Views/Media/MediaMessageView.swift','bitchat/App/PeerListModel.swift','bitchat/App/PrivacyScreen.swift','bitchat/ViewModels/ChatViewModel.swift','bitchat/Utils/Theme.swift',
    'bitchat/Services/KeychainManager.swift','bitchat/Views/AppInfoView.swift','bitchat/Views/ContentHeaderView.swift',
    'bitchat/ViewModels/ChatViewModelBootstrapper.swift',
    'bitchat/Services/BLE/BLENoisePacketHandler.swift','bitchat/Services/BLE/BLEService.swift',
    'bitchat/ViewModels/ChatPrivateConversationCoordinator.swift',
    # Blocked people screen (0033): read-only list of blocked identities, reviewed by hash.
    'bitchat/Identity/SecureIdentityStateManager.swift','bitchatTests/BrandBlockedTests.swift',
    # Debug-only demo mode for store screenshots (0034): AppRuntime/BitchatApp hooks already listed.
    'bitchatTests/BrandDemoTests.swift',
    *['bitchat/'+p for p in ['Views/BridgePeopleList.swift','Views/Components/ConnectivityStatusBanner.swift','Views/Components/DeliveryStatusView.swift','Views/Components/PanicWipeBlockedBanner.swift','Views/FingerprintView.swift','Views/GeohashPeopleList.swift','Views/GroupChatList.swift','Views/Image Viewers/ImagePreviewView.swift','Views/Media/LiveVoiceBadge.swift','Views/Media/VoiceNoteView.swift','Views/RecentChatList.swift']],
    'bitchatShareExtension/ShareViewController.swift',
    'bitchat/Localizable.xcstrings','bitchatShareExtension/Localization/Localizable.xcstrings',
    'bitchat/Brand/*','bitchat/Assets.xcassets/PassmotIcon.appiconset/*',
    'bitchat/Assets.xcassets/BrandHandoff.imageset/Contents.json',
    'bitchat/Assets.xcassets/BrandHandoff.imageset/mains-transmission.png',
    'bitchat/Assets.xcassets/PassmotLaunchLogo.imageset/*','bitchat/LaunchScreen.storyboard',
    'bitchat/Assets.xcassets/passmot_*.imageset/*','bitchat/Assets.xcassets/PassmotLogoOnForest.imageset/*',
    'bitchat.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved']
}

def git(dest,*args):
    return subprocess.check_output(['git','-C',str(dest),*args],text=True).strip()

def changed_files(dest):
    return sorted(set(filter(None,git(dest,'diff','--name-only','HEAD').splitlines()+git(dest,'ls-files','--others','--exclude-standard').splitlines())))

def verify(platform,dest,cfg):
    from prepare import ROOT, digest
    lock=json.loads((ROOT/'upstream.lock').read_text())[platform]
    assert git(dest,'rev-parse','HEAD') == lock['sha'], 'Wrong upstream SHA'
    assert git(dest,'rev-parse',f"refs/tags/{lock['tag']}^{{commit}}") == lock['sha'], 'Wrong upstream tag'
    changed=changed_files(dest)
    forbidden=[p for p in changed if not any(fnmatch.fnmatchcase(p,rule) for rule in ALLOWED[platform])]
    assert not forbidden, f'Unauthorized upstream differences: {forbidden}'
    assert not git(dest,'diff','--name-only','--diff-filter=D','HEAD'), 'Deleted upstream source'
    if platform=='android':
        from protocol_inventory import reviewed_android_changes
        reviewed_android_changes(dest)
        manifest=(dest/'app/src/main/AndroidManifest.xml').read_text()
        assert manifest.count('${applicationId}.permission.FORCE_FINISH')==2
        assert 'android:protectionLevel="signature"' in manifest
        assert 'android:scheme="bitchat"' not in manifest
        assert '${applicationId}.fileprovider' in manifest
        # MainActivity and all startup/permission coordinators remain byte-for-byte upstream.
        assert git(dest,'diff','HEAD','--',ANDROID_PACKAGE+'MainActivity.kt')==''
        constants=ANDROID_PACKAGE+'util/AppConstants.kt'
        before=git(dest,'show','HEAD:'+constants)
        after=(dest/constants).read_text().strip()
        for suffix in ['ACTION_FORCE_FINISH','permission.FORCE_FINISH']:
            after=after.replace('com.bitchat.android.BuildConfig.APPLICATION_ID + ".'+suffix+'"','"com.bitchat.android.'+suffix+'"')
        assert before==after,'Protocol constants changed beyond approved install identity'
        assert 'val all: List<ApkDownloadSource> = emptyList()' in (dest/ANDROID_PACKAGE/'util/ApkDownloadSource.kt').read_text()
        client=(dest/ANDROID_PACKAGE/'util/GitHubReleaseClient.kt').read_text()
        assert client.index('if (!releasesEnabled)') < client.index('mutex.withLock')
        assert git(dest,'diff','HEAD','--',ANDROID_PACKAGE+'util/UniversalApkManager.kt')=='', 'APK trust checks changed'
        build=(dest/'app/build.gradle.kts').read_text()
        assert f'applicationId = "{cfg["ANDROID_APPLICATION_ID"]}"' in build
        assert f'versionName = "{cfg["PRODUCT_VERSION"]}"' in build
        assert f'versionCode = {cfg["PRODUCT_BUILD"]}' in build
        # Pinned Reticulum stack; Python sources stay limited to the Meshmo overlay.
        assert 'install("-r", "requirements-meshmo.txt")' in build and 'install("rns' not in build
        from prepare import ROOT as _root
        pins=(dest/'app/requirements-meshmo.txt').read_text()
        assert pins==(_root/'overlay/android/requirements-meshmo.txt').read_text(), 'Python pins differ from the overlay'
        reqs=[l for l in pins.replace('\\\n',' ').splitlines() if l.strip() and not l.lstrip().startswith('#')]
        assert all('--hash=sha256:' in l for l in reqs), 'Every Python requirement needs a hash'
        assert any(l.startswith('rns==1.6.2 ') for l in reqs) and any(l.startswith('lxmf==1.3.2 ') for l in reqs)
        python=sorted(str(f.relative_to(dest/'app/src/main/python')) for f in (dest/'app/src/main/python').rglob('*') if f.is_file())
        assert python==['jnius/__init__.py','meshmo_lxmf.py','meshmo_rnode.py','meshmo_room.py','usb4a/__init__.py','usb4a/usb.py','usbserial4a/__init__.py'], f'Unexpected Python sources: {python}'
        for rel in ['app/src/debug/res','app/src/release/res','app/src/main/res']:
            for f in (dest/rel).glob('values*/strings.xml'):
                ET.parse(f)
    else:
        from protocol_inventory import reviewed_changes
        reviewed_changes('ios',dest)
        # One script phase only, the Python runtime installer, which is what lets
        # Release.xcconfig turn script sandboxing off.
        from prepare_ios import PYTHON_PHASE, PYTHON_PHASE_ID
        pbx=(dest/'bitchat.xcodeproj/project.pbxproj').read_text()
        assert pbx.count('isa = PBXShellScriptBuildPhase;')==1 and PYTHON_PHASE in pbx, 'Unexpected Xcode script phase'
        assert pbx.count(PYTHON_PHASE_ID)==2, 'Python phase must belong to the iOS app target only'
        for rel in ['bitchat/Info.plist','bitchatShareExtension/Info.plist']:
            data=plistlib.loads((dest/rel).read_bytes())
            assert data['CFBundleDisplayName']==cfg['BRAND_NAME']
            assert data['AppGroupID']=='$(APP_GROUP_ID)'
            if 'CFBundleURLTypes' in data:
                assert data['CFBundleURLTypes'][0]['CFBundleURLSchemes']==[cfg['IOS_URL_SCHEME']]
                assert data.get('LSApplicationQueriesSchemes')==['bitchat']
        release=(dest/'Configs/Release.xcconfig').read_text()
        assert 'DEVELOPMENT_TEAM =\n' in release and 'L3N5LHJD5Y' not in release
        assert cfg['IOS_BUNDLE_ID'] in release and cfg['IOS_APP_GROUP'] in release
        for rel in ['bitchat/bitchat.entitlements','bitchatShareExtension/bitchatShareExtension.entitlements']:
            assert not git(dest,'diff','HEAD','--',rel), 'Upstream entitlements unexpectedly changed'
            ent=plistlib.loads((dest/rel).read_bytes())
            assert ent['com.apple.security.application-groups']==['$(APP_GROUP_ID)']
            assert 'keychain-access-groups' not in ent, 'Unreviewed shared keychain entitlement'
        assert not git(dest,'diff','HEAD','--','bitchat/Services/NetworkActivationService.swift')
        for f in [dest/'bitchat/Localizable.xcstrings',dest/'bitchatShareExtension/Localization/Localizable.xcstrings']:
            before=json.loads(git(dest,'show','HEAD:'+str(f.relative_to(dest))))
            after=json.loads(f.read_text())
            assert before['strings'].keys()==after['strings'].keys(),'Localization keys changed'
        # Every vendored dependency, including Arti, remains covered by upstream's Git tree.
    provenance=dest.parent/'provenance.json'
    if provenance.exists():
        data=json.loads(provenance.read_text())
        for rel,expected in data.get('changed_sha256',{}).items():
            assert (dest/rel).is_file() and digest(dest/rel)==expected,f'Prepared source drift: {rel}'
        assert set(changed)==set(data['changed_sha256']),'Prepared file set changed'
    print(f'{platform}: verified {len(changed)} authorized changed/added files')
    return changed

if __name__=='__main__':
    from prepare import config
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('platform',choices=['android','ios']);p.add_argument('source',type=Path)
    a=p.parse_args();verify(a.platform,a.source.resolve(),config())
