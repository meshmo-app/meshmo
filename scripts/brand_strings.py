"""Write Android string overrides that replace the displayed bitchat name.

Only texts that differ from upstream are written, into a higher-priority resource
set (src/debug and src/release), so upstream translations keep flowing in.
Plain-language copy from overlay/android/copy.json replaces jargon for the
keys it lists; keys missing upstream are skipped. Sentences start with a capital.

Usage: brand_strings.py <upstream res dir> <output res dir>
Environment: BRAND_NAME, BRAND_USERS_FR, BRAND_USERS_EN.
"""
from __future__ import annotations

import json
import os
import re
import sys
from pathlib import Path
from xml.sax.saxutils import escape
import xml.etree.ElementTree as ET

STRING_RE = re.compile(r'<string\s+name="([^"]+)"([^>]*)>(.*?)</string>', re.S)
# "bitchat" as a displayed name, never inside a technical identifier
# (bitchat://, bitchat1:, bitchat-…, bitchat.free, share_bitchat…).
# A literal "\\n" (escaped newline in Android XML) also starts a word.
NAME_RE = re.compile(r'(?:(?<=\\n)|(?<![\w./@-]))[Bb]it[Cc]hat(?![\w:/-]|\.\w)')
USERS_RE = re.compile(r'(?<![\w./@-])bitchatters\b')
FORMAT_RE = re.compile(r'%[0-9$.*-]*[a-zA-Z]')
COPY_PATH = Path(__file__).resolve().parents[1] / 'overlay/android/copy.json'


def brand(text: str, name: str, users: str | None) -> str:
    if users:
        text = USERS_RE.sub(lambda _: users, text)
    return NAME_RE.sub(lambda _: name, text)


# Names upstream writes in lowercase in its English and French texts.
PROPER_NOUNS = {
    'bluetooth': 'Bluetooth', 'cashu': 'Cashu', 'imessage': 'iMessage', 'ip': 'IP', 'lightning': 'Lightning',
    'nostr': 'Nostr', 'qr': 'QR', 'sms': 'SMS', 'tor': 'Tor',
}
NOUN_RE = re.compile(r'(?<![\w./@:\\-])(' + '|'.join(PROPER_NOUNS) + r')(?![\w:/])')
# First letter of a text (after an emoji or a quote) and of each sentence that follows.
START_RE = re.compile(r'^(?!\s)([^\w%/<@#&\\]*)([^\W\d_])(\S*)')
NEXT_RE = re.compile(r'(?<=[\w)@\'’"»])(\u00a0?[.?!]\s+)([^\W\d_])')
ABBREVIATION_RE = re.compile(r'(?:^|[\s(])(?:[a-z]\.)*[a-z]$|\b(?:etc|env|ex|max|min|vs)$')


def upper(letter: str, lang: str) -> str:
    # Georgian has no sentence capitals, though Unicode defines uppercase forms.
    if '\u10d0' <= letter <= '\u10ff':
        return letter
    if letter == 'i' and lang == 'tr':
        return '\u0130'
    return letter.upper()


def sentence_case(text: str, lang: str) -> str:
    """Start sentences with a capital: upstream writes many of its texts in lowercase."""
    if lang in ('en', 'fr'):
        text = NOUN_RE.sub(lambda m: PROPER_NOUNS[m[1]], text)
    if lang == 'fr':
        text = re.sub(r' (?=[?!:;](?:\s|$))', '\u00a0', text)

    def start(match):
        word = match[2] + match[3]
        if '/' in word or word.startswith(('bitchat', 'iMessage')):
            return match[0]
        return match[1] + upper(match[2], lang) + match[3]

    def following(match):
        if ABBREVIATION_RE.search(text[:match.start()]):
            return match[0]
        return match[1] + upper(match[2], lang)

    return START_RE.sub(start, NEXT_RE.sub(following, text))


def safe(value: str) -> str:
    return escape(value).replace("'", "\\'").replace('"', '\\"')


def read_strings(path: Path) -> list[tuple[str, str, str]]:
    return STRING_RE.findall(path.read_text(encoding="utf-8"))


def locale_overrides(
    directory: str,
    entries: list[tuple[str, str, str]],
    default: dict[str, str],
    copy: dict[str, str],
    name: str,
    users: str | None,
) -> list[str]:
    lang = directory.removeprefix('values').lstrip('-').split('-')[0] or 'en'
    overrides = []
    for key, attrs, text in entries:
        # Legal attributions stay verbatim. Technical tokens are excluded by NAME_RE.
        if any(word in key.lower() for word in ('license', 'copyright', 'credit', 'attribution')):
            continue
        new = brand(text, name, users)
        if key == 'app_name':
            new = name
        if key in copy:
            new = safe(copy[key])
        if key != 'app_name':
            new = sentence_case(new, lang)
        # Rebranding must never change formatting arguments.
        assert FORMAT_RE.findall(text) == FORMAT_RE.findall(new), key
        if new != text:
            overrides.append(f'    <string name="{key}"{attrs}>{new}</string>')
    # Copy for keys this locale does not translate yet.
    present = {key for key, _, _ in entries}
    for key, value in copy.items():
        if key in present or key not in default:
            continue
        new = sentence_case(safe(value), lang)
        assert FORMAT_RE.findall(default[key]) == FORMAT_RE.findall(new), key
        overrides.append(f'    <string name="{key}">{new}</string>')
    return overrides


def main() -> int:
    src, out = Path(sys.argv[1]), Path(sys.argv[2])
    name = safe(os.environ["BRAND_NAME"])
    users_by_dir = {
        "values": safe(os.environ.get("BRAND_USERS_EN", "")),
        "values-fr": safe(os.environ.get("BRAND_USERS_FR", "")),
    }
    default_path = src / "values/strings.xml"
    default_entries = read_strings(default_path) if default_path.exists() else []
    default = {key: text for key, _, text in default_entries}
    copy_by_dir = json.loads(COPY_PATH.read_text(encoding="utf-8"))
    total = 0
    for f in sorted(src.glob("values*/strings.xml")):
        directory = f.parent.name
        entries = default_entries if f == default_path else read_strings(f)
        overrides = locale_overrides(
            directory, entries, default, copy_by_dir.get(directory, {}), name, users_by_dir.get(directory)
        )
        if not overrides:
            continue
        dest = out / directory / "strings.xml"
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            "<!-- Generated by scripts/brand_strings.py. Do not edit. -->\n"
            '<resources xmlns:tools="http://schemas.android.com/tools">\n' + "\n".join(overrides) + "\n</resources>\n",
            encoding="utf-8",
        )
        ET.parse(dest)
        total += len(overrides)
    if total == 0:
        print("brand_strings: no strings found, upstream resource layout changed", file=sys.stderr)
        return 1
    print(f"brand_strings: {total} strings overridden")
    return 0


if __name__ == "__main__":
    sys.exit(main())
