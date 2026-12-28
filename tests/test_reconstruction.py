import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/'scripts'))
from brand_strings import brand, sentence_case

class BrandingContract(unittest.TestCase):
    def test_protocol_tokens_links_and_addresses_are_not_rebranded(self):
        source='bitchat://verify/x bitchat1:xyz bitchat-verify-v1 https://bitchat.free user@bitchat.free'
        self.assertEqual(source,brand(source,'Passmot',None))

    def test_sentences_start_with_a_capital(self):
        for lang, before, after in (
            ('en', 'bluetooth is off. turn on tor', 'Bluetooth is off. Turn on Tor'),
            ('en', '📍 note left', '📍 Note left'),
            ('fr', '%@ bloqué. seul ? touche ici', '%@ bloqué. Seul\u00a0? Touche ici'),
            ('en', 'nobody yet... messages, e.g. this', 'Nobody yet... messages, e.g. this'),
            ('tr', 'iptal', '\u0130ptal'),
        ):
            self.assertEqual(sentence_case(before, lang), after)
        for text in ('wss://relay.example.com', 'bitchat://geohash/u09t', '%@ cashuA…', ' (you)', '%@ [? people]', '/msg @name', '\u10d8\u10db\u10d4\u10d3\u10d8'):
            self.assertEqual(sentence_case(text, 'en'), text)

    def test_human_label_can_be_renamed(self):
        self.assertEqual('Welcome to Passmot, Passmot users',brand('Welcome to bitchat, bitchatters','Passmot','Passmot users'))

    def test_xml_escaping_placeholders_and_legal_attribution_survive(self):
        base=Path(tempfile.mkdtemp(prefix='brand-contract-'))
        src=base/'src/values';src.mkdir(parents=True)
        (src/'strings.xml').write_text('''<resources>
<string name="app_name">bitchat</string>
<string name="greeting">bitchat %1$s</string>
<string name="license_credit">Copyright bitchat</string>
<string name="protocol">bitchat://verify/%1$s</string>
</resources>''')
        env={**os.environ,'BRAND_NAME':'A & B', 'BRAND_USERS_EN':'A & B users'}
        subprocess.run([sys.executable,'-I',str(ROOT/'scripts/brand_strings.py'),str(src.parent),str(base/'out')],env=env,check=True,capture_output=True)
        items={x.attrib['name']:x.text for x in ET.parse(base/'out/values/strings.xml').getroot()}
        self.assertEqual(items['app_name'],'A & B')
        self.assertEqual(items['greeting'],'A & B %1$s')
        self.assertNotIn('license_credit',items)
        self.assertNotIn('protocol',items)

class FrenchWording(unittest.TestCase):
    def test_no_name_follows_a_word_that_needs_an_elision(self):
        # "de Alice" is wrong and names are not known in advance: the sentence must work with any of them.
        for path in ('overlay/ios/fr.lproj/Brand.strings','overlay/android/res/values-fr/brand.xml','overlay/ios/copy.json'):
            for line in (ROOT/path).read_text().splitlines():
                # The command name of "Impossible de /hug" and the hidden bitchat rooms sheet are not names of people.
                if 'command.action.not_found' in line or 'location_channels.quick_join' in line: continue
                with self.subTest(path=path,line=line.strip()):
                    self.assertNotRegex(line,r'\b(?:[Dd]e|[Qq]ue|[Jj]usque) %(?:\d\$)?[@s]')

if __name__=='__main__': unittest.main()
