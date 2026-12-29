"""Check that protocol, crypto and transport sources are the upstream ones.

Every tracked file under PREFIXES must be byte-identical to the locked commit, except the
edits reviewed by hash (REVIEWS). Paths are relative to the upstream repository.
"""
import hashlib
import json
from pathlib import Path
import subprocess

PATCHES = Path(__file__).resolve().parent.parent / 'patches'

ANDROID_PACKAGE = 'app/src/main/java/com/bitchat/android/'

PREFIXES = {
    'android': [
        ANDROID_PACKAGE + folder
        for folder in [
            'protocol/',
            'crypto/',
            'noise/',
            'mesh/',
            'nostr/',
            'sync/',
            'services/',
            # The Kotlin package is "wifiaware", its folder is "wifi-aware".
            'wifi-aware/',
            'identity/',
            'net/',
            'model/',
        ]
    ],
    'ios': [
        'bitchat/' + folder
        for folder in [
            'Noise/',
            'Protocols/',
            'Nostr/',
            'Sync/',
            'Services/',
        ]
    ],
}

# Changed files under PREFIXES that no manifest pins by hash.
EXCEPTIONS = {
    'android': [],
    'ios': [],
}

BLE_LIFECYCLE_FILES = {
    ANDROID_PACKAGE + 'mesh/BluetoothGattServerManager.kt',
    ANDROID_PACKAGE + 'mesh/BluetoothGattClientManager.kt',
}

BLE_DELIVERY_FILES = {
    ANDROID_PACKAGE + 'mesh/BluetoothMeshService.kt',
    ANDROID_PACKAGE + 'services/MessageRouter.kt',
}

LXMF_EXCHANGE_FILES = {
    ANDROID_PACKAGE + 'mesh/MessageHandler.kt',
    ANDROID_PACKAGE + 'mesh/BluetoothMeshService.kt',
}

# Private message sending, storage rule and panic wipe: outside the protocol prefixes but pinned
# by hash all the same, with one link per patch that edits them.
PRIVATE_CHAT_FILES = {
    ANDROID_PACKAGE + 'ui/PrivateChatManager.kt',
}

LXMF_TRANSPORT_FILES = {
    ANDROID_PACKAGE + 'ui/ChatViewModel.kt',
    ANDROID_PACKAGE + 'ui/PrivateChatManager.kt',
}

CHAT_VIEW_MODEL_FILES = {
    ANDROID_PACKAGE + 'ui/ChatViewModel.kt',
}

READ_RECEIPT_FILES = {
    ANDROID_PACKAGE + 'nostr/NostrDirectMessageHandler.kt',
    ANDROID_PACKAGE + 'ui/ChatViewModel.kt',
    ANDROID_PACKAGE + 'ui/MeshDelegateHandler.kt',
}

GROUP_MESH_FILES = {
    ANDROID_PACKAGE + 'mesh/PacketProcessor.kt',
    ANDROID_PACKAGE + 'mesh/BluetoothMeshService.kt',
    ANDROID_PACKAGE + 'mesh/MessageHandler.kt',
    ANDROID_PACKAGE + 'model/PeerCapabilities.kt',
}

GROUP_SYNC_FILES = {
    ANDROID_PACKAGE + 'sync/GossipSyncManager.kt',
    ANDROID_PACKAGE + 'model/RequestSyncPacket.kt',
}

RELAY_FILES = {
    ANDROID_PACKAGE + 'mesh/MessageHandler.kt',
}

QUEUED_DM_FILES = {
    ANDROID_PACKAGE + 'services/MessageRouter.kt',
    ANDROID_PACKAGE + 'mesh/MeshCore.kt',
}

DIRECT_DM_FILES = {
    ANDROID_PACKAGE + 'services/MessageRouter.kt',
}

AWAY_DM_FILES = {
    ANDROID_PACKAGE + 'services/MessageRouter.kt',
    ANDROID_PACKAGE + 'nostr/NostrBackgroundEventProcessor.kt',
}

BLE_PERMISSION_FILES = {
    ANDROID_PACKAGE + 'mesh/BluetoothPermissionManager.kt',
}

BLE_ADVERTISING_FILES = {
    ANDROID_PACKAGE + 'mesh/BluetoothConnectionManager.kt',
    ANDROID_PACKAGE + 'mesh/BluetoothGattServerManager.kt',
}

IOS_KEYCHAIN_FILES = {
    'bitchat/Services/KeychainManager.swift',
}

# Service start-up, outside the protocol prefixes but pinned by hash all the same, with one
# link per patch that edits it.
IOS_ROUTER_FILES = {
    'bitchat/ViewModels/ChatViewModelBootstrapper.swift',
}

IOS_EXCHANGE_FILES = {
    'bitchat/Services/BLE/BLENoisePacketHandler.swift',
    'bitchat/Services/BLE/BLEService.swift',
    'bitchat/ViewModels/ChatViewModelBootstrapper.swift',
}

IOS_RELAY_FILES = {
    'bitchat/Services/BLE/BLENoisePacketHandler.swift',
}

# Identity store, outside the protocol prefixes but pinned by hash all the same.
IOS_IDENTITY_FILES = {
    'bitchat/Identity/SecureIdentityStateManager.swift',
}

# Who may change a private group, outside the protocol prefixes but pinned by hash all the same.
IOS_GROUP_FILES = {
    'bitchat/ViewModels/ChatGroupCoordinator.swift',
}

IOS_CONNECTION_FILES = {
    'bitchat/Services/BLE/BLERadioController.swift',
}

IOS_READ_RECEIPT_FILES = {
    'bitchat/Services/PrivateChatManager.swift',
}

# In series order: the manifest in patches/<platform>/, the files it must list, what the reviewed edit does.
REVIEWS = {
    'android': [
        (
            '0008-reviewed-hashes.json',
            BLE_LIFECYCLE_FILES,
            'Acquire Bluetooth handles at start; retain handles for stop. No wire/UUID changes.',
        ),
        (
            '0014-reviewed-hashes.json',
            PRIVATE_CHAT_FILES,
            'System messages about blocked people read from string resources instead of inline English. '
            'Same conditions, same local display; nothing is sent.',
        ),
        (
            '0028-reviewed-hashes.json',
            BLE_DELIVERY_FILES,
            'Retain queued mesh DMs until acknowledged by their recipient. Existing Noise packets and message IDs.',
        ),
        (
            '0029-reviewed-hashes.json',
            LXMF_TRANSPORT_FILES,
            'Meshmo LXMF transport: a private message is first offered to the LXMF transport and skips '
            'MessageRouter only when its conversation is LXMF-only; a message received over LXMF is stored '
            'like one received over Nostr; the panic wipe also erases LXMF data and, when Reticulum ran, ends '
            'the process afterwards; a cleared view model is detached from brand code. Mesh and Nostr sending, '
            'Noise and storage formats unchanged.',
        ),
        (
            '0030-reviewed-hashes.json',
            LXMF_EXCHANGE_FILES,
            'Meshmo LXMF address exchange: Noise plaintext type 0xFA handed to brand code before NoisePayload '
            'decoding; raw plaintext sent for the current Noise generation. Noise, Nostr and existing payloads '
            'unchanged.',
        ),
        (
            '0031-reviewed-hashes.json',
            CHAT_VIEW_MODEL_FILES,
            'Antenna screens: the route MessageRouter chose for a private message is reported to brand code, '
            'for display. Routing unchanged.',
        ),
        (
            '0032-reviewed-hashes.json',
            CHAT_VIEW_MODEL_FILES,
            'Public antenna room: a message typed while that room is on screen is handed to brand code and '
            'never sent on the mesh. Other channels and private messages unchanged.',
        ),
        (
            '0033-reviewed-hashes.json',
            CHAT_VIEW_MODEL_FILES,
            'Blocked people screen: internal access to the existing DataManager that holds the block lists. '
            'Block semantics and persistence unchanged.',
        ),
        (
            '0035-reviewed-hashes.json',
            GROUP_MESH_FILES,
            'Private groups, ported from bitchat iOS v1.8.0 into brand code: a broadcast of packet type 0x25 '
            'is handed to brand code and kept for sync, its relay unchanged; Noise plaintext types 0x06 and '
            '0x07 are handed to brand code before NoisePayload decoding; a sealed group message is broadcast '
            'unsigned as type 0x25, as iOS does; our announce signing key signs group state and messages '
            'through two accessors; the GROUPS capability is advertised. Noise, packet format, existing '
            'packet types and identity storage unchanged.',
        ),
        (
            '0036-reviewed-hashes.json',
            GROUP_SYNC_FILES,
            'Private groups, sync backfill as on iOS: fresh 0x25 broadcasts are kept in a brand store and '
            'covered by the sync filter; a sync request ends with the iOS types field (TLV 0x04) naming '
            'announces, messages and group messages; that field is decoded from received requests and group '
            'messages are served only to a request that names them. Filter, announces and public messages '
            'unchanged.',
        ),
        (
            '0037-reviewed-hashes.json',
            CHAT_VIEW_MODEL_FILES,
            'Private groups: a message typed in a "group_" conversation is handed to brand code and never '
            'reaches the private message router; the panic wipe also erases group keys and rosters; brand '
            'code is told when the view model is created and cleared. Other conversations unchanged.',
        ),
        (
            '0040-reviewed-hashes.json',
            RELAY_FILES,
            'Antenna sharing: Noise plaintext type 0xFB handed to brand code before NoisePayload decoding, '
            'with the TTL left on its packet. Noise crypto, handshake, wire format and existing payloads '
            'unchanged.',
        ),
        (
            '0045-reviewed-hashes.json',
            QUEUED_DM_FILES,
            'Queued mesh DMs: a new Noise session starts their retry delay again; an acknowledgment received '
            'over Wi-Fi Aware takes them off the queue, as one received over Bluetooth does. Same packets, '
            'message IDs and routes.',
        ),
        (
            '0051-reviewed-hashes.json',
            CHAT_VIEW_MODEL_FILES,
            'Favorites: the nickname saved with a star goes through brand code, which replaces a technical ID '
            'by the name already known. Keys, favorite state, notices and storage format unchanged.',
        ),
        (
            '0053-reviewed-hashes.json',
            {ANDROID_PACKAGE + 'mesh/BluetoothMeshService.kt'},
            'Private groups: notify brand code after a verified announcement or completed key exchange. '
            'Session handling, packet formats and the announcement result stay unchanged.',
        ),
        (
            '0054-reviewed-hashes.json',
            DIRECT_DM_FILES,
            'Mesh DMs sent on an open session join the queued ones, in memory, until their recipient '
            'acknowledges them. Same packets, message IDs, routes and retry delays.',
        ),
        (
            '0057-reviewed-hashes.json',
            AWAY_DM_FILES,
            'DMs handed to Nostr also stay queued for the mesh, in memory, until their recipient acknowledges '
            'them by either way or 24 hours pass. Nostr gets each message once. Nostr events, mesh packets, '
            'message IDs, encryption and storage unchanged.',
        ),
        (
            '0058-reviewed-hashes.json',
            BLE_PERMISSION_FILES,
            'Bluetooth starts without the location permission from Android 12, where BLUETOOTH_SCAN is declared '
            'neverForLocation. Up to Android 11 the same permissions are required. Scanning, advertising, '
            'packets and encryption unchanged.',
        ),
        (
            '0060-reviewed-hashes.json',
            READ_RECEIPT_FILES,
            'Read receipts: with the setting off, the receipt of a message I read is marked as handled and not '
            'sent. With it on, same receipts, routes and formats. Delivery acknowledgments unchanged.',
        ),
        (
            '0069-reviewed-hashes.json',
            BLE_ADVERTISING_FILES,
            'A change of power mode restarts the Bluetooth advertising, which takes a new address, only when no '
            'device is connected or the new mode is stronger; a weaker one waits for the last device to leave. '
            'Advertised data, packets, encryption and storage unchanged.',
        ),
    ],
    'ios': [
        (
            '0001-reviewed-hashes.json',
            IOS_KEYCHAIN_FILES,
            'Install identity: the Keychain service name comes from brand.env and the access group is the '
            'configured App Group. Two constants; Keychain queries, accessibility and stored formats unchanged.',
        ),
        (
            '0030-reviewed-hashes.json',
            IOS_ROUTER_FILES,
            'Add the LXMF transport to the message router, after Bluetooth and before Nostr, and start it with '
            'the runtime services. Bluetooth, Noise, Nostr and storage code unchanged.',
        ),
        (
            '0031-reviewed-hashes.json',
            IOS_EXCHANGE_FILES,
            'LXMF address exchange v2: Noise plaintext type 0xFA handled before NoisePayloadType decoding with '
            'the generation of the session that decrypted it; read-only access to that session\'s remote static '
            'key and to our static public key, for the signed binding; sent with the existing session '
            'encryption, only while the expected session generation is live; the exchange starts with the '
            'runtime services, on the Bluetooth service. Noise crypto, handshake and wire format unchanged.',
        ),
        (
            '0033-reviewed-hashes.json',
            IOS_IDENTITY_FILES,
            'Blocked people screen: one read-only getter listing the social identities marked blocked, read '
            'under the store\'s queue. Block semantics, persistence, Keychain use and encryption unchanged.',
        ),
        (
            '0037-reviewed-hashes.json',
            IOS_RELAY_FILES,
            'Antenna sharing: Noise plaintext type 0xFB handed to brand code before NoisePayloadType decoding, '
            'with the TTL left on its packet. Noise crypto, handshake, wire format and existing payloads '
            'unchanged.',
        ),
        (
            '0044-reviewed-hashes.json',
            IOS_ROUTER_FILES,
            'The LXMF transport is given the Nostr transport, so that a message for a contact known by antenna '
            'also goes over the Internet and read receipts go there. Order of the transports, Bluetooth, Noise, '
            'Nostr and storage code unchanged.',
        ),
        (
            '0051-reviewed-hashes.json',
            IOS_GROUP_FILES,
            'Private groups: states sent are reported to brand code, which sends the current one again at the '
            "creator's next session with a member; a group I left or was excluded from comes back only when the "
            'creator puts me back; no group key goes to a blocked person or is accepted from one; a rotation that '
            'cannot be signed is undone. Checks on the sender, the signature, the creator and the epoch, wire '
            'formats and group storage unchanged.',
        ),
        (
            '0054-reviewed-hashes.json',
            IOS_READ_RECEIPT_FILES,
            'Read receipts: with the setting off, the receipt of a message I read is marked as handled and not '
            'sent. With it on, same receipts, routes and formats. Delivery acknowledgments unchanged.',
        ),
        (
            '0060-reviewed-hashes.json',
            IOS_CONNECTION_FILES,
            'An Android phone already connected is not connected a second time when its Bluetooth address '
            'changes; it is known by the identifier it advertises. Devices without one keep the upstream '
            'behaviour. Packets, encryption and storage unchanged.',
        ),
    ],
}


def upstream_bytes(dest, rel):
    return subprocess.check_output(['git', '-C', str(dest), 'show', 'HEAD:' + rel])


def reviewed_changes(platform, dest):
    """Check every reviewed protocol-area edit by its before/after SHA-256.

    Manifests apply in series order. A file edited by several patches forms a chain: the
    first "upstream_sha256" is the upstream file, each later one is the previous patch's
    "patched_sha256", and the last "patched_sha256" is the prepared file.
    """
    chains = {}
    for manifest, scope, reason in REVIEWS[platform]:
        expected = json.loads((PATCHES / platform / manifest).read_text())
        if set(expected) != scope:
            raise ValueError(f'Unexpected review scope: {manifest}')
        for rel, hashes in sorted(expected.items()):
            chains.setdefault(rel, []).append((manifest, hashes, reason))
    rows = []
    for rel, chain in sorted(chains.items()):
        current = hashlib.sha256(upstream_bytes(dest, rel)).hexdigest()
        for manifest, hashes, reason in chain:
            if hashes['upstream_sha256'] != current:
                raise ValueError(f'Unreviewed protocol source: {rel} ({manifest})')
            rows.append({
                'path': rel,
                'manifest': manifest,
                'upstream_sha256': current,
                'patched_sha256': hashes['patched_sha256'],
                'reason': reason,
            })
            current = hashes['patched_sha256']
        if hashlib.sha256((dest / rel).read_bytes()).hexdigest() != current:
            raise ValueError(f'Unreviewed protocol source: {rel}')
    return rows


def inventory(platform, dest):
    """Run the whole check and return the evidence written to protocol-inventory.json."""
    tracked = subprocess.check_output(['git', '-C', str(dest), 'ls-files', '-z'], text=True).split('\0')
    reviewed = reviewed_changes(platform, dest)
    exceptions = EXCEPTIONS[platform] + sorted({row['path'] for row in reviewed})
    rows = []
    for rel in tracked:
        if not any(rel.startswith(prefix) for prefix in PREFIXES[platform]) or rel in exceptions:
            continue
        current = (dest / rel).read_bytes()
        if upstream_bytes(dest, rel) != current:
            raise ValueError(f'Protocol/transport source changed: {rel}')
        rows.append({'path': rel, 'sha256': hashlib.sha256(current).hexdigest()})
    return {
        'scope': 'Unchanged source evidence; does not prove on-device interoperability',
        'unchanged': rows,
        'exceptions': exceptions,
        'reviewed_changes': reviewed,
    }
