#!/usr/bin/env python3
"""Seed a local Xcode package cache from the exact upstream dependency revision."""
import argparse
import json
from pathlib import Path
import tempfile

from prepare import ROOT, run

# The revision and tag checks below are assert statements, which Python drops with -O or PYTHONOPTIMIZE.
if not __debug__:
    raise SystemExit('seed-ios-dependency.py must not run with -O or PYTHONOPTIMIZE: its checks would be skipped')


def tag_commit(repository, tag):
    return run('git', 'rev-parse', f'refs/tags/{tag}^{{commit}}', cwd=repository)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('prepared', type=Path)
    parser.add_argument('--source', type=Path, help='Existing official dependency clone; SHA and tag are verified')
    args = parser.parse_args()

    resolved = json.loads((args.prepared / 'Package.resolved').read_text())
    pin = next(x for x in resolved['pins'] if x['identity'] == 'swift-secp256k1')
    version = pin['state']['version']
    revision = pin['state']['revision']
    cache = ROOT / 'build/swift-package-cache'
    cache.mkdir(parents=True, exist_ok=True)

    source = args.source
    if source is None:
        source = Path(tempfile.mkdtemp(prefix='secp256k1-', dir=ROOT / 'build')) / 'source'
        run('git', '-c', 'http.version=HTTP/1.1', 'clone', '--depth', '1', '--branch', version, pin['location'], source)
    assert run('git', 'rev-parse', 'HEAD', cwd=source) == revision, 'Wrong dependency revision'
    assert tag_commit(source, version) == revision, 'Wrong dependency tag'

    # Xcode 26.5/SwiftPM cache key observed for this canonical URL. A future Xcode
    # may use another key and fetch normally; the locked revision still applies.
    repo = cache / 'repositories/swift-secp256k1-2eb9e3c5'
    if not repo.exists():
        repo.parent.mkdir(parents=True, exist_ok=True)
        run('git', 'clone', '--bare', '--no-hardlinks', source, repo)
        run('git', 'remote', 'set-url', 'origin', pin['location'], cwd=repo)
    assert tag_commit(repo, version) == revision
    print(cache)


if __name__ == '__main__':
    main()
