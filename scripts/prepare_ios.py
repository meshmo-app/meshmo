"""iOS half of prepare.py: install identity, the overlay, the renamed texts and the Python runtime."""
import json
import plistlib
import re
import shutil

from brand_strings import brand, sentence_case

# printf-style arguments of a catalog value; renaming must leave them untouched.
FORMAT_RE = re.compile(r'%[0-9$.*-]*[@a-zA-Z]')
# The "value" entries of a string catalog, in file order.
CATALOG_VALUE_RE = re.compile(r'("value"\s*:\s*)("(?:[^"\\]|\\.)*")')
LEGAL_WORDS = ('license', 'copyright', 'credit', 'attribution')
# Plain-language copy of the share extension, which has its own catalog.
SHARE_COPY = {
    'en': {'share.status.saved_for_review': '✓ Saved in {name}. Open the app to review.'},
    'fr': {'share.status.saved_for_review': '✓ Enregistré dans {name}. Ouvre l’app pour vérifier.'},
}
# Texts inserted in the middle of another one: they keep their lowercase.
FRAGMENT_KEYS = (
    'command.trace.you', 'content.delivery.reason.', 'content.input.group_placeholder',
    'content.input.nickname_placeholder', 'content.input.note_placeholder', 'content.input.token_placeholder',
    'geohash_people.state.', 'mesh_peers.state.', 'notices.fades',
)

PYTHON_PHASE_ID = '5A1C0DE0B7A1C0DE00000001'
PYTHON_PHASE = (
    f'\t\t{PYTHON_PHASE_ID} /* Install Python runtime */ = {{\n'
    '\t\t\tisa = PBXShellScriptBuildPhase;\n'
    '\t\t\talwaysOutOfDate = 1;\n'
    '\t\t\tname = "Install Python runtime";\n'
    '\t\t\tshellPath = /bin/sh;\n'
    '\t\t\tshellScript = "/bin/sh \\"$PROJECT_DIR/../python/install_python.sh\\"\\n";\n'
    '\t\t};\n'
)


def configure(root, dest, cfg, replace):
    set_identity(dest, cfg, replace)
    copy_overlay(root, dest, cfg)
    brand_info_plists(dest, cfg)
    # Catalog values only: never replace localization keys, source code, or network formats.
    # Plain-language copy (overlay/ios/copy.json) goes to the main catalog only.
    copy = json.loads((root / 'overlay/ios/copy.json').read_text())
    rebrand_catalog(dest / 'bitchat/Localizable.xcstrings', cfg, copy)
    rebrand_catalog(dest / 'bitchatShareExtension/Localization/Localizable.xcstrings', cfg, SHARE_COPY)
    shutil.copytree(
        root / 'overlay/ios/Assets.xcassets/PassmotIcon.appiconset',
        dest / 'bitchat/Assets.xcassets/PassmotIcon.appiconset',
    )
    resolved = dest / 'bitchat.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved'
    resolved.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(dest / 'Package.resolved', resolved)
    embed_python(root, dest, replace)


def set_identity(dest, cfg, replace):
    # Local builds have no Apple team and no provisioning. No upstream identity is reused.
    xc = dest / 'Configs/Release.xcconfig'
    replace(xc, 'MARKETING_VERSION = 1.8.0', f'MARKETING_VERSION = {cfg["PRODUCT_VERSION"]}')
    replace(xc, 'CURRENT_PROJECT_VERSION = 1', f'CURRENT_PROJECT_VERSION = {cfg["PRODUCT_BUILD"]}')
    # L3N5LHJD5Y is upstream's Apple team.
    replace(xc, 'DEVELOPMENT_TEAM = L3N5LHJD5Y', 'DEVELOPMENT_TEAM =')
    replace(
        xc,
        'PRODUCT_BUNDLE_IDENTIFIER = chat.bitchat',
        f'PASSMOT_BUNDLE_ID = {cfg["IOS_BUNDLE_ID"]}\nPRODUCT_BUNDLE_IDENTIFIER = $(PASSMOT_BUNDLE_ID)',
    )
    replace(xc, 'APP_GROUP_ID = group.chat.bitchat', f'APP_GROUP_ID = {cfg["IOS_APP_GROUP"]}')
    xc.write_text(xc.read_text() + '\nCODE_SIGNING_ALLOWED = NO\nCODE_SIGNING_REQUIRED = NO\n')
    # Remove the optional Local.xcconfig include, avoiding hidden overrides of provenance.
    replace(
        dest / 'Configs/Debug.xcconfig',
        '#include? "Local.xcconfig"',
        '// Local identity is generated in Release.xcconfig from brand.env.',
    )

    pbx = dest / 'bitchat.xcodeproj/project.pbxproj'
    for suffix, count in (('.ShareExtension', 2), ('.tests', 4), ('', 4)):
        replace(
            pbx,
            f'PRODUCT_BUNDLE_IDENTIFIER = "$(PRODUCT_BUNDLE_IDENTIFIER){suffix}";',
            f'PRODUCT_BUNDLE_IDENTIFIER = "$(PASSMOT_BUNDLE_ID){suffix}";',
            count,
        )
    replace(
        pbx,
        'INFOPLIST_KEY_CFBundleDisplayName = bitchat;',
        f'INFOPLIST_KEY_CFBundleDisplayName = "{cfg["BRAND_NAME"]}";',
        6,
    )
    replace(pbx, 'CODE_SIGNING_ALLOWED = YES;', 'CODE_SIGNING_ALLOWED = NO;', 10)
    replace(pbx, 'CODE_SIGNING_REQUIRED = YES;', 'CODE_SIGNING_REQUIRED = NO;', 10)
    for icon in ('AppIconDebug', 'AppIcon'):
        replace(
            pbx,
            f'ASSETCATALOG_COMPILER_APPICON_NAME = {icon};',
            'ASSETCATALOG_COMPILER_APPICON_NAME = PassmotIcon;',
            2,
        )
    replace(
        pbx,
        'ASSETCATALOG_COMPILER_INCLUDE_ALL_APPICON_ASSETS = YES;',
        'ASSETCATALOG_COMPILER_INCLUDE_ALL_APPICON_ASSETS = NO;',
        4,
    )


def copy_overlay(root, dest, cfg):
    for test in (root / 'overlay/ios-tests').glob('*.swift'):
        shutil.copy2(test, dest / 'bitchatTests' / test.name)
    # Preserve the selected upstream Xcode project and its target membership.
    target = dest / 'bitchat/Brand'
    shutil.copytree(root / 'overlay/ios', target, ignore=shutil.ignore_patterns('Assets.xcassets', 'copy.json'))
    for imageset in sorted((root / 'overlay/ios/Assets.xcassets').glob('*.imageset')):
        shutil.copytree(imageset, dest / 'bitchat/Assets.xcassets' / imageset.name)

    swift = 'import Foundation\n\n// Generated from brand.env by scripts/prepare_ios.py.\nenum BrandConfig {\n'
    constants = [
        ('BRAND_NAME', 'displayName'),
        ('IOS_BUNDLE_ID', 'bundleID'),
        ('IOS_APP_GROUP', 'appGroup'),
        ('IOS_KEYCHAIN_SERVICE', 'keychainService'),
        ('IOS_URL_SCHEME', 'urlScheme'),
    ]
    for key, name in constants:
        swift += f'    static let {name} = {json.dumps(cfg[key], ensure_ascii=False)}\n'
    (target / 'BrandConfig.swift').write_text(swift + '}\n')


def brand_info_plists(dest, cfg):
    for rel in ['bitchat/Info.plist', 'bitchatShareExtension/Info.plist']:
        path = dest / rel
        info = plistlib.loads(path.read_bytes())
        info['CFBundleDisplayName'] = cfg['BRAND_NAME']
        for key, value in info.items():
            if key.endswith('UsageDescription'):
                info[key] = brand(value, cfg['BRAND_NAME'], None)
        if 'CFBundleURLTypes' in info:
            info['CFBundleURLTypes'][0]['CFBundleURLSchemes'] = [cfg['IOS_URL_SCHEME']]
            # Lets Meshmo tell that bitchat is installed on the same phone (Brand/BrandBitchatNotice.swift).
            info['LSApplicationQueriesSchemes'] = ['bitchat']
        path.write_bytes(plistlib.dumps(info, sort_keys=False))


def rebrand_catalog(path, cfg, copy):
    """Rename bitchat in the values of a string catalog, then apply `copy` ({language: {key: text}}).

    Every text then starts its sentences with a capital.
    """
    if not path.is_file():
        raise ValueError(f'Missing catalog {path}')
    original = path.read_text()
    catalog = json.loads(original)
    users = {'fr': cfg['BRAND_USERS_FR'], 'en': cfg['BRAND_USERS_EN']}

    def walk(node, lang=None):
        if isinstance(node, dict):
            if 'stringUnit' in node:
                unit = node['stringUnit']
                old = unit['value']
                # The header logo reads "<name>/", so help text pointing at it follows.
                new = re.sub(r'(?<![\w./@:-])bitchat/(?!/)', cfg['BRAND_NAME'] + '/', old)
                new = brand(new, cfg['BRAND_NAME'], users.get(lang))
                assert FORMAT_RE.findall(old) == FORMAT_RE.findall(new)
                unit['value'] = new
            for key, item in node.items():
                # The first "fr" or "en" key on the way down names the language of everything below it.
                walk(item, key if lang is None and isinstance(item, dict) and key in users else lang)
        elif isinstance(node, list):
            for item in node:
                walk(item, lang)

    for key, item in catalog['strings'].items():
        # Legal attributions stay verbatim.
        if not any(word in key.lower() for word in LEGAL_WORDS):
            walk(item)

    # A key missing upstream raises KeyError: the copy fails closed on upstream key drift.
    for lang, entries in copy.items():
        for key, value in entries.items():
            locs = catalog['strings'][key]['localizations']
            value = value.replace('{name}', cfg['BRAND_NAME'])
            source = locs.get('en', {}).get('stringUnit', {}).get('value', key)
            assert FORMAT_RE.findall(source) == FORMAT_RE.findall(value), key
            locs[lang]['stringUnit']['value'] = value

    def capitalize(node, lang):
        if isinstance(node, dict):
            if 'stringUnit' in node:
                unit = node['stringUnit']
                old = unit['value']
                unit['value'] = sentence_case(old, lang.split('-')[0])
                assert FORMAT_RE.findall(old) == FORMAT_RE.findall(unit['value'])
            for item in node.values():
                capitalize(item, lang)

    for key, item in catalog['strings'].items():
        if key.startswith(FRAGMENT_KEYS) or any(word in key.lower() for word in LEGAL_WORDS):
            continue
        for lang, node in item.get('localizations', {}).items():
            capitalize(node, lang)

    # Keep catalog whitespace/order verbatim to make a small, reviewable diff: only the
    # values that changed are written back, at their place in the original text.
    updated = iter(match[1] for match in CATALOG_VALUE_RE.findall(json.dumps(catalog, ensure_ascii=False)))

    def replace_value(match):
        value = next(updated)
        return match.group(0) if json.loads(value) == json.loads(match.group(2)) else match.group(1) + value

    output = CATALOG_VALUE_RE.sub(replace_value, original)
    assert json.loads(output) == catalog
    path.write_text(output)


def embed_python(root, dest, replace):
    """Reticulum/LXMF runtime (overlay/ios-python), outside the source tree in ../python."""
    from fetch_ios_python import fetch
    runtime = dest.parent / 'python'
    shutil.copytree(fetch(), runtime, symlinks=True, ignore=shutil.ignore_patterns('complete'))
    spec = root / 'overlay/ios-python'
    (runtime / 'app').mkdir()
    for name in ('brand_lxmf.py', 'brand_mailbox.py', 'brand_relay.py', 'brand_rnode.py'):
        shutil.copy2(spec / name, runtime / 'app' / name)
    for name in ('install_python.sh', 'stdlib-exclude.txt'):
        shutil.copy2(spec / name, runtime / name)
    # The wheels of rns and lxmf carry no license file.
    shutil.copy2(root / 'licenses/Reticulum-License.txt', runtime / 'app' / 'Reticulum-License.txt')

    # The app target runs it last, after the extension is embedded and before signing.
    pbx = dest / 'bitchat.xcodeproj/project.pbxproj'
    replace(
        pbx,
        '/* Begin PBXSourcesBuildPhase section */',
        '/* Begin PBXShellScriptBuildPhase section */\n' + PYTHON_PHASE
        + '/* End PBXShellScriptBuildPhase section */\n\n/* Begin PBXSourcesBuildPhase section */',
    )
    replace(
        pbx,
        '\t\t\t\tB6C356449BAE4E0F650565D1 /* Embed Foundation Extensions */,\n\t\t\t);',
        '\t\t\t\tB6C356449BAE4E0F650565D1 /* Embed Foundation Extensions */,\n'
        f'\t\t\t\t{PYTHON_PHASE_ID} /* Install Python runtime */,\n\t\t\t);',
    )
    xc = dest / 'Configs/Release.xcconfig'
    xc.write_text(
        xc.read_text()
        + '// The project\'s only script phase copies the Python runtime from ../python.\n'
        + 'ENABLE_USER_SCRIPT_SANDBOXING = NO\n'
    )
