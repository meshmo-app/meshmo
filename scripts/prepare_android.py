from pathlib import Path
import os
import shutil
import subprocess

def configure(root, dest, cfg, replace):
    build = dest/'app/build.gradle.kts'
    replace(build, 'applicationId = "com.bitchat.droid"', f'applicationId = "{cfg["ANDROID_APPLICATION_ID"]}"')
    replace(build, 'versionCode = 42', f'versionCode = {cfg["PRODUCT_BUILD"]}')
    replace(build, 'versionName = "2.2.0"', f'versionName = "{cfg["PRODUCT_VERSION"]}"')
    replace(build, 'BITCHAT_GITHUB_RELEASE_CERT_SHA256', 'PASSMOT_RELEASE_CERT_SHA256', 3)
    target=dest/'app/src/main/java/com/bitchat/android/brand'
    target.mkdir(parents=True)
    for f in (root/'overlay/android/java/brand').glob('*.kt'):
        shutil.copy2(f,target/f.name)
    # Store screenshot demo: debug source set only, absent from release builds.
    demo=dest/'app/src/debug/java/com/bitchat/android/brand/demo'
    demo.mkdir(parents=True)
    for f in (root/'overlay/android/debug/java/brand/demo').glob('*.kt'):
        shutil.copy2(f,demo/f.name)
    for f in (root/'overlay/android/res').rglob('*'):
        if f.is_file():
            target=dest/'app/src/main/res'/f.relative_to(root/'overlay/android/res')
            target.parent.mkdir(parents=True,exist_ok=True)
            shutil.copy2(f,target)
    # Reticulum/LXMF peer and the placeholder modules it needs, run by Chaquopy.
    python_overlay=root/'overlay/android/python'
    for f in python_overlay.rglob('*.py'):
        if '__pycache__' in f.parts: continue
        target=dest/'app/src/main/python'/f.relative_to(python_overlay)
        target.parent.mkdir(parents=True,exist_ok=True)
        shutil.copy2(f,target)
    # Pinned Python wheels for Chaquopy (versions and SHA-256), read by app/build.gradle.kts.
    shutil.copy2(root/'overlay/android/requirements-meshmo.txt',dest/'app/requirements-meshmo.txt')
    env={**os.environ, **cfg}
    for variant in ('debug','release'):
        subprocess.run(['python3','-I',str(root/'scripts/brand_strings.py'),str(dest/'app/src/main/res'),str(dest/f'app/src/{variant}/res')],env=env,check=True)
    tests=dest/'app/src/test/kotlin/com/bitchat/android'
    test_overlay=root/'overlay/android/test'
    for f in test_overlay.rglob('*.kt'):
        relative=f.relative_to(test_overlay)
        target=tests/('util' if len(relative.parts) == 1 else relative.parent)/f.name
        target.parent.mkdir(parents=True,exist_ok=True)
        shutil.copy2(f,target)
    # Tests of debug-only code run in the debug unit test variant.
    debug_tests=dest/'app/src/testDebug/kotlin/com/bitchat/android'
    debug_overlay=root/'overlay/android/test-debug'
    for f in debug_overlay.rglob('*.kt'):
        target=debug_tests/f.relative_to(debug_overlay)
        target.parent.mkdir(parents=True,exist_ok=True)
        shutil.copy2(f,target)
