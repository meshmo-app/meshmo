#!/usr/bin/env python3
"""Build Android debug or release artifacts, or unsigned iOS artifacts, and record provenance."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys

from prepare import prepare, digest, config
from verify import verify

# Same defaults as scripts/test-android.sh.
DEFAULT_JAVA_HOME = '/Applications/Android Studio.app/Contents/jbr/Contents/Home'
DEFAULT_ANDROID_HOME = Path.home() / 'Library/Android/sdk'

APK_GLOB = 'app/build/outputs/apk/**/*.apk'
BUNDLE_GLOB = 'app/build/outputs/bundle/**/*.aab'

# The upload key never enters the repository: the keystore lives outside it and its
# password stays in the macOS Keychain.
DEFAULT_UPLOAD_KEYSTORE = Path.home() / 'Documents/Passmot/signature/passmot-upload.jks'
UPLOAD_KEY_ALIAS = 'passmot-upload'
UPLOAD_KEY_KEYCHAIN_SERVICE = 'passmot-android-upload-key'
UPLOAD_KEY_KEYCHAIN_ACCOUNT = 'passmot'


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('platform', choices=['android', 'ios'])
    parser.add_argument('--ios-target', choices=['device', 'simulator'], default='device')
    parser.add_argument(
        '--ios-configuration',
        choices=['Debug', 'Release'],
        help='Defaults to Release/mainnet for device, Debug/testnet for simulator',
    )
    parser.add_argument('--swift-package-cache', type=Path)
    parser.add_argument('--offline', action='store_true', help='Use cached Android dependencies only')
    parser.add_argument(
        '--android-release',
        action='store_true',
        help='Build the Play Store bundle (.aab) and sign it with the upload key',
    )
    parser.add_argument('--source', help='Local upstream clone used for a new preparation')
    parser.add_argument('--prepared', type=Path, help='Already prepared source directory (verified again)')
    return parser.parse_args()


def android_command(args, dest, env, manifest):
    """Set up the Android toolchain in `env` and return the Gradle command."""
    env.setdefault('ANDROID_HOME', str(DEFAULT_ANDROID_HOME))
    env['JAVA_HOME'] = env.get('PASSMOT_JAVA_HOME', DEFAULT_JAVA_HOME)
    (dest / 'local.properties').write_text(f'sdk.dir={env["ANDROID_HOME"]}\n')
    versions = subprocess.run([env['JAVA_HOME'] + '/bin/java', '-version'], capture_output=True, text=True)
    manifest['java'] = versions.stderr
    return [
        './gradlew',
        '-Dorg.gradle.java.home=' + env['JAVA_HOME'],
        '--no-daemon',
        *(['--offline'] if args.offline else []),
        ':app:bundleRelease' if args.android_release else ':app:assembleDebug',
    ]


def ios_command(args, dest, configuration, derived_data, manifest):
    """Return the xcodebuild command. Project, scheme and DerivedData naming as in scripts/test-ios.sh."""
    device = args.ios_target == 'device'
    command = [
        'xcodebuild',
        '-project', 'bitchat.xcodeproj',
        '-scheme', 'bitchat (iOS)',
        '-configuration', configuration,
        '-sdk', 'iphoneos' if device else 'iphonesimulator',
        '-destination', 'generic/platform=iOS' if device else 'generic/platform=iOS Simulator',
        '-derivedDataPath', str(derived_data),
        '-clonedSourcePackagesDirPath', str(dest.parent / 'SourcePackages'),
        '-disableAutomaticPackageResolution',
        '-onlyUsePackageVersionsFromResolvedFile',
        'CODE_SIGNING_ALLOWED=NO',
        'CODE_SIGNING_REQUIRED=NO',
        'DEVELOPMENT_TEAM=',
        'build',
    ]
    if args.swift_package_cache:
        command += ['-packageCachePath', str(args.swift_package_cache.resolve()), '-skipPackageUpdates']
    manifest['ios_target'] = args.ios_target
    manifest['ios_configuration'] = configuration
    manifest['ble_network'] = 'mainnet' if configuration == 'Release' else 'testnet'
    manifest['installable_on_iphone'] = False  # This command never signs or provisions.
    manifest['xcode'] = subprocess.check_output(['xcodebuild', '-version'], text=True)
    return command


def sign_bundles(dest, env, log_path):
    """Sign every built .aab with the upload key and verify it. Returns 0 only if all of them pass."""
    keystore = Path(os.environ.get('PASSMOT_UPLOAD_KEYSTORE', DEFAULT_UPLOAD_KEYSTORE))
    password = subprocess.run(
        [
            'security', 'find-generic-password',
            '-s', UPLOAD_KEY_KEYCHAIN_SERVICE,
            '-a', UPLOAD_KEY_KEYCHAIN_ACCOUNT,
            '-w',
        ],
        capture_output=True,
        text=True,
    ).stdout.strip()
    if not keystore.is_file() or not password:
        raise SystemExit(f'Upload key missing: {keystore} or its Keychain entry')
    jarsigner = env['JAVA_HOME'] + '/bin/jarsigner'
    # The password reaches jarsigner through the environment, never on its command line.
    sign_env = {**env, 'PASSMOT_KS_PASS': password}
    bundles = sorted(dest.glob(BUNDLE_GLOB))
    with log_path.open('a') as log:
        if not bundles:
            log.write(f'No bundle to sign: {BUNDLE_GLOB} matches nothing\n')
            return 1
        for bundle in bundles:
            sign = [
                jarsigner,
                '-keystore', str(keystore),
                '-storepass:env', 'PASSMOT_KS_PASS',
                '-sigalg', 'SHA256withRSA',
                '-digestalg', 'SHA-256',
                str(bundle),
                UPLOAD_KEY_ALIAS,
            ]
            result = subprocess.run(sign, cwd=dest, env=sign_env, stdout=log, stderr=subprocess.STDOUT)
            if result.returncode == 0:
                check = [jarsigner, '-verify', str(bundle)]
                result = subprocess.run(check, cwd=dest, env=env, stdout=log, stderr=subprocess.STDOUT)
            if result.returncode:
                return result.returncode
    return 0


def main():
    args = parse_args()
    ios_configuration = args.ios_configuration or ('Release' if args.ios_target == 'device' else 'Debug')
    ios_build_name = args.ios_target + '-' + ios_configuration.lower()
    dest = args.prepared.resolve() if args.prepared else prepare(args.platform, args.source)
    manifest_path = dest.parent / 'provenance.json'
    manifest = json.loads(manifest_path.read_text())
    if manifest['platform'] != args.platform or manifest['brand'] != config():
        raise ValueError('Prepared identity/platform differs; prepare a fresh checkout')
    verify(args.platform, dest, config())

    env = os.environ.copy()
    if args.platform == 'android':
        command = android_command(args, dest, env, manifest)
        log_path = dest.parent / 'build.log'
    else:
        derived_data = dest.parent / ('DerivedData-' + ios_build_name)
        command = ios_command(args, dest, ios_configuration, derived_data, manifest)
        log_path = dest.parent / ('build-' + ios_build_name + '.log')
    manifest['command'] = command
    manifest['build_log'] = log_path.name
    print(f'Build directory: {dest}\nLog: {log_path}', flush=True)
    with log_path.open('w') as log:
        exit_code = subprocess.run(command, cwd=dest, env=env, stdout=log, stderr=subprocess.STDOUT).returncode
    if exit_code == 0 and args.android_release:
        exit_code = sign_bundles(dest, env, log_path)
        manifest['signed_with'] = UPLOAD_KEY_ALIAS if exit_code == 0 else None
    manifest['build_status'] = 'passed' if exit_code == 0 else 'failed'
    manifest['exit_code'] = exit_code

    if args.platform == 'android':
        artifacts = dest.glob(BUNDLE_GLOB if args.android_release else APK_GLOB)
    else:
        sdk = '-iphoneos' if args.ios_target == 'device' else '-iphonesimulator'
        products = derived_data / 'Build/Products' / (ios_configuration + sdk)
        artifacts = (f for f in products.rglob('*') if f.is_file())
    manifest['artifacts'] = {str(f.relative_to(dest.parent)): digest(f) for f in artifacts}
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + '\n')
    print(f'Build {manifest["build_status"]}: {manifest_path}')
    if exit_code:
        print('\n'.join(log_path.read_text(errors='replace').splitlines()[-40:]))
    sys.exit(exit_code)


if __name__ == '__main__':
    main()
