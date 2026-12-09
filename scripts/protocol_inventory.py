"""Record unchanged protocol/crypto/transport inputs, using repository-relative paths."""
import hashlib
import json
from pathlib import Path
import subprocess

PREFIXES={
'android':['app/src/main/java/com/bitchat/android/'+p for p in ['protocol/','crypto/','noise/','mesh/','nostr/','sync/','services/','wifiaware/']],
'ios':['bitchat/'+p for p in ['Noise/','Protocols/','Nostr/','Sync/','Services/']]
}
EXCEPTIONS={'android':[], 'ios':['bitchat/Services/KeychainManager.swift']}

BLE_LIFECYCLE_FILES = {
    'app/src/main/java/com/bitchat/android/mesh/BluetoothGattServerManager.kt',
    'app/src/main/java/com/bitchat/android/mesh/BluetoothGattClientManager.kt',
}

BLE_DELIVERY_FILES = {
    'app/src/main/java/com/bitchat/android/mesh/BluetoothMeshService.kt',
    'app/src/main/java/com/bitchat/android/services/MessageRouter.kt',
}

IOS_ROUTER_FILES = {
    'bitchat/ViewModels/ChatViewModelBootstrapper.swift',
}

IOS_EXCHANGE_FILES = {
    'bitchat/Services/BLE/BLENoisePacketHandler.swift',
    'bitchat/Services/BLE/BLEService.swift',
}

REVIEWS = {
    'android': [
        ('0008-reviewed-hashes.json', BLE_LIFECYCLE_FILES, 'Acquire Bluetooth handles at start; retain handles for stop. No wire/UUID changes.'),
        ('0028-reviewed-hashes.json', BLE_DELIVERY_FILES, 'Retain queued mesh DMs until acknowledged by their recipient. Existing Noise packets and message IDs.'),
    ],
    'ios': [
        ('0030-reviewed-hashes.json', IOS_ROUTER_FILES, 'Add the LXMF transport to the message router, after Bluetooth and before Nostr, and start it with the LXMF address exchange. Bluetooth, Noise, Nostr and storage code unchanged.'),
        ('0031-reviewed-hashes.json', IOS_EXCHANGE_FILES, 'LXMF address exchange: Noise plaintext type 0xFA handled before NoisePayloadType decoding, and sent with the existing session encryption, only while the expected session generation is live. Noise crypto, handshake and wire format unchanged.'),
    ],
}

def reviewed_android_changes(dest):
    return reviewed_changes('android', dest)

def reviewed_changes(platform, dest):
    root = Path(__file__).resolve().parent.parent/'patches'/platform
    rows = []
    for manifest, scope, reason in REVIEWS[platform]:
        expected = json.loads((root/manifest).read_text())
        if set(expected) != scope:
            raise ValueError(f'Unexpected review scope: {manifest}')
        for rel, hashes in sorted(expected.items()):
            original = subprocess.check_output(['git','-C',str(dest),'show','HEAD:'+rel])
            before = hashlib.sha256(original).hexdigest()
            after = hashlib.sha256((dest/rel).read_bytes()).hexdigest()
            if before != hashes['upstream_sha256'] or after != hashes['patched_sha256']:
                raise ValueError(f'Unreviewed source: {rel}')
            rows.append({'path':rel, 'upstream_sha256':before, 'patched_sha256':after, 'reason':reason})
    return rows

def inventory(platform,dest):
    tracked=subprocess.check_output(['git','-C',str(dest),'ls-files','-z'],text=True).split('\0')
    rows=[]
    reviewed = reviewed_changes(platform, dest)
    exceptions = EXCEPTIONS[platform] + [row['path'] for row in reviewed]
    for rel in tracked:
        if not any(rel.startswith(p) for p in PREFIXES[platform]) or rel in exceptions: continue
        original=subprocess.check_output(['git','-C',str(dest),'show','HEAD:'+rel])
        current=(dest/rel).read_bytes()
        if original!=current: raise ValueError(f'Protocol/transport source changed: {rel}')
        rows.append({'path':rel,'sha256':hashlib.sha256(current).hexdigest()})
    return {'scope':'Unchanged source evidence; does not prove on-device interoperability',
            'unchanged':rows,'exceptions':exceptions,'reviewed_changes':reviewed}
