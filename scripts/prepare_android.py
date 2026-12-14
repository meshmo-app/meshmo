"""Android half of prepare.py: install identity, then the overlay copied onto the patched tree."""
import os
import shutil
import subprocess
import sys


def copy_file(source, target):
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, target)


def copy_files(source, target, pattern, recursive=True):
    """Copy the files of `source` that match `pattern` to the same relative path under `target`."""
    found = source.rglob(pattern) if recursive else source.glob(pattern)
    for f in sorted(found):
        if f.is_file():
            copy_file(f, target / f.relative_to(source))


def set_identity(dest, cfg, replace):
    build = dest / 'app/build.gradle.kts'
    replace(build, 'applicationId = "com.bitchat.droid"', f'applicationId = "{cfg["ANDROID_APPLICATION_ID"]}"')
    replace(build, 'versionCode = 42', f'versionCode = {cfg["PRODUCT_BUILD"]}')
    replace(build, 'versionName = "2.2.0"', f'versionName = "{cfg["PRODUCT_VERSION"]}"')
    replace(build, 'BITCHAT_GITHUB_RELEASE_CERT_SHA256', 'PASSMOT_RELEASE_CERT_SHA256', 3)


def copy_tests(overlay, dest):
    tests = dest / 'app/src/test/kotlin/com/bitchat/android'
    test_overlay = overlay / 'test'
    for f in sorted(test_overlay.rglob('*.kt')):
        relative = f.relative_to(test_overlay)
        # A subfolder of overlay/android/test is the Kotlin package of its tests. A file at the top
        # (BrandReleasePolicyTest.kt) declares "com.bitchat.android.util", next to the classes it tests.
        folder = 'util' if len(relative.parts) == 1 else relative.parent
        copy_file(f, tests / folder / f.name)
    # Tests of debug-only code run in the debug unit test variant.
    copy_files(overlay / 'test-debug', dest / 'app/src/testDebug/kotlin/com/bitchat/android', '*.kt')


def configure(root, dest, cfg, replace):
    overlay = root / 'overlay/android'
    set_identity(dest, cfg, replace)

    # mkdir fails if upstream ever ships a "brand" package of its own.
    brand = dest / 'app/src/main/java/com/bitchat/android/brand'
    brand.mkdir(parents=True)
    copy_files(overlay / 'java/brand', brand, '*.kt', recursive=False)
    # Store screenshot demo: debug source set only, absent from release builds.
    demo = dest / 'app/src/debug/java/com/bitchat/android/brand/demo'
    demo.mkdir(parents=True)
    copy_files(overlay / 'debug/java/brand/demo', demo, '*.kt', recursive=False)

    copy_files(overlay / 'res', dest / 'app/src/main/res', '*')
    # Reticulum/LXMF peer and the placeholder modules it needs, run by Chaquopy.
    copy_files(overlay / 'python', dest / 'app/src/main/python', '*.py')
    # Pinned Python wheels for Chaquopy (versions and SHA-256), read by app/build.gradle.kts.
    shutil.copy2(overlay / 'requirements-meshmo.txt', dest / 'app/requirements-meshmo.txt')

    # String overrides that replace the displayed bitchat name, one set per build variant.
    env = {**os.environ, **cfg}
    for variant in ('debug', 'release'):
        subprocess.run(
            [
                sys.executable, '-I', str(root / 'scripts/brand_strings.py'),
                str(dest / 'app/src/main/res'), str(dest / f'app/src/{variant}/res'),
            ],
            env=env,
            check=True,
        )

    copy_tests(overlay, dest)
