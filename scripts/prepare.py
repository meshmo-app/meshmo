#!/usr/bin/env python3
"""Create a fresh, pinned native source tree. Never reuse or erase a checkout."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess
import sys
import tempfile
from datetime import datetime, timezone

ROOT = Path(__file__).resolve().parent.parent


def run(*args, cwd=None):
    return subprocess.check_output([str(a) for a in args], cwd=cwd, text=True).strip()


def config():
    values = {}
    for line in (ROOT / 'brand.env').read_text().splitlines():
        if not line.strip() or line.lstrip().startswith('#'):
            continue
        key, raw = line.split('=', 1)
        parts = shlex.split(raw, comments=True)
        if len(parts) != 1:
            raise ValueError(f'Invalid value: {key}')
        values[key] = parts[0]
    for key in ('ANDROID_APPLICATION_ID', 'IOS_BUNDLE_ID', 'IOS_APP_GROUP', 'IOS_KEYCHAIN_SERVICE'):
        # Reverse domain with at least 2 parts, as Android and Apple require (app.meshmo).
        if not re.fullmatch(r'[a-z][a-z0-9]*(?:\.[a-z][a-z0-9]*)+', values[key]):
            raise ValueError(f'Invalid local identifier: {key}')
    if not re.fullmatch(r'[a-z][a-z0-9-]+', values['IOS_URL_SCHEME']):
        raise ValueError('Invalid URL scheme')
    if not re.fullmatch(r'\d+\.\d+\.\d+', values['PRODUCT_VERSION']):
        raise ValueError('Version must be major.minor.patch')
    if not values['PRODUCT_BUILD'].isdigit() or int(values['PRODUCT_BUILD']) < 1:
        raise ValueError('Build must be a positive integer')
    if any(c in values['BRAND_NAME'] for c in '\r\n"\\'):
        raise ValueError('Brand name contains unsupported characters')
    return values


def replace(path, old, new, count=1):
    text = path.read_text()
    actual = text.count(old)
    if actual != count:
        raise ValueError(f'{path}: expected {count} occurrences of {old!r}, found {actual}')
    path.write_text(text.replace(old, new))


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def inputs():
    """SHA-256 of everything a preparation reads from this repository."""
    files = [ROOT / 'brand.env', ROOT / 'upstream.lock']
    for name in ('scripts', 'patches', 'overlay'):
        files += [
            p for p in (ROOT / name).rglob('*')
            # Hidden files (.DS_Store) and bytecode are not inputs.
            if p.is_file() and '__pycache__' not in p.parts and not p.name.startswith('.')
        ]
    return {str(p.relative_to(ROOT)): digest(p) for p in sorted(files)}


def clone_locked(lock, origin, dest):
    """Clone the locked tag and refuse a tag or HEAD that is not the locked commit."""
    run('git', 'clone', '--no-hardlinks', '--single-branch', '--depth', '1', '--branch', lock['tag'], origin, dest)
    if run('git', 'rev-parse', 'HEAD', cwd=dest) != lock['sha']:
        raise ValueError('Upstream HEAD differs from locked SHA; preserved checkout for inspection')
    if run('git', 'rev-parse', f"refs/tags/{lock['tag']}^{{commit}}", cwd=dest) != lock['sha']:
        raise ValueError('Tag differs from locked SHA')


def apply_series(platform, dest):
    """Apply the patches listed in patches/<platform>/series, in order."""
    series = ROOT / 'patches' / platform / 'series'
    for name in series.read_text().splitlines():
        if not name.strip() or name.startswith('#'):
            continue
        if '/' in name or not name.endswith('.patch'):
            raise ValueError('Invalid patch series entry')
        patch = series.parent / name
        run('git', 'apply', '--check', patch, cwd=dest)
        run('git', 'apply', patch, cwd=dest)


def prepare(platform, source=None):
    cfg = config()
    lock = json.loads((ROOT / 'upstream.lock').read_text())[platform]
    (ROOT / 'build').mkdir(exist_ok=True)
    base = Path(tempfile.mkdtemp(prefix=f'{platform}-', dir=ROOT / 'build'))
    dest = base / 'source'
    clone_locked(lock, source or lock['repo'], dest)
    apply_series(platform, dest)
    if platform == 'android':
        from prepare_android import configure
    else:
        from prepare_ios import configure
    configure(ROOT, dest, cfg, replace)
    # verify.py imports this module, hence the late imports here.
    from verify import verify
    # provenance.json is written below, from the list of files this verification returns.
    changed = verify(platform, dest, cfg, require_provenance=False)
    manifest = {
        'created_utc': datetime.now(timezone.utc).isoformat(),
        'platform': platform,
        'upstream': lock,
        'brand': cfg,
        'overlay_commit': run('git', 'rev-parse', 'HEAD', cwd=ROOT),
        'overlay_dirty': bool(run('git', 'status', '--porcelain', cwd=ROOT)),
        'inputs_sha256': inputs(),
        'source': str(dest),
        'diff_stat': run('git', 'diff', '--stat', cwd=dest),
        'git_version': run('git', '--version'),
        'python_version': 'Python ' + sys.version.split()[0],
        'build_status': 'prepared-only',
        'changed_sha256': {p: digest(dest / p) for p in changed},
    }
    from protocol_inventory import inventory
    (base / 'protocol-inventory.json').write_text(json.dumps(inventory(platform, dest), indent=2) + '\n')
    (base / 'provenance.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + '\n')
    (base / 'upstream-diff.patch').write_text(run('git', 'diff', '--binary', cwd=dest) + '\n')
    return dest


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('platform', choices=['android', 'ios'])
    parser.add_argument('--source', help='Optional local upstream clone (tag and SHA are still verified)')
    args = parser.parse_args()
    print(prepare(args.platform, args.source))
