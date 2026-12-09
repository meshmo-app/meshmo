#!/usr/bin/env python3
"""Download the pinned iOS Python runtime and packages into build/cache/ios-python.

BeeWare's Python.xcframework is checked against the SHA-256 of overlay/ios-python/runtime.json;
packages are installed per iOS platform with pip --require-hashes from requirements.txt.
A finished cache directory is reused as is; nothing outside build/ is written.
"""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT/'overlay/ios-python'


def lock_digest():
    data = (SPEC/'runtime.json').read_bytes() + (SPEC/'requirements.txt').read_bytes()
    return hashlib.sha256(data).hexdigest()[:16]


def download(url, expected, target):
    digest = hashlib.sha256()
    with urllib.request.urlopen(url, timeout=120) as response, target.open('wb') as out:
        while chunk := response.read(1 << 20):
            digest.update(chunk)
            out.write(chunk)
    if digest.hexdigest() != expected:
        raise ValueError(f'{url}: SHA-256 {digest.hexdigest()} differs from the pinned {expected}')


def pip_python():
    """A Python with pip, any version: pip only downloads and unpacks the iOS wheels."""
    for candidate in (sys.executable, shutil.which('python3')):
        if candidate and subprocess.run([candidate, '-m', 'pip', '--version'], capture_output=True).returncode == 0:
            return candidate
    raise SystemExit('pip is required: python3 -m ensurepip --user')


def fetch():
    runtime = json.loads((SPEC/'runtime.json').read_text())
    cache = ROOT/'build/cache/ios-python'/lock_digest()
    if (cache/'complete').is_file():
        return cache
    cache.parent.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix='ios-python-', dir=cache.parent))
    archive = work/'python.tar.gz'
    download(runtime['python']['url'], runtime['python']['sha256'], archive)
    with tarfile.open(archive) as tar:
        members = [m for m in tar.getmembers() if m.name.startswith('Python.xcframework/')]
        tar.extractall(work, members=members, filter='data')
    archive.unlink()
    indexes = runtime['indexes']
    for sdk, platform in runtime['platforms'].items():
        subprocess.run([pip_python(), '-m', 'pip', 'install', '--disable-pip-version-check', '--no-compile',
                        '--target', str(work/f'app_packages-{sdk}'), '--platform', platform,
                        '--python-version', '3.13', '--implementation', 'cp', '--only-binary=:all:',
                        '--no-deps', '--require-hashes', '-r', str(SPEC/'requirements.txt'),
                        '--index-url', indexes[0], *[x for i in indexes[1:] for x in ('--extra-index-url', i)]],
                       check=True)
        shutil.rmtree(work/f'app_packages-{sdk}'/'bin', ignore_errors=True)
    (work/'complete').write_text(json.dumps(runtime, indent=2)+'\n')
    if cache.exists():
        shutil.rmtree(cache)
    work.rename(cache)
    return cache


if __name__ == '__main__':
    print(fetch())
