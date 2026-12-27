// Prints fixed test vectors produced by bitchat iOS v1.8.0's own GroupProtocol.swift (unmodified).
import BitFoundation
import CryptoKit
import Foundation

func seed(_ byte: UInt8) -> Data { Data(repeating: byte, count: 32) }
func line(_ name: String, _ data: Data) { print("\(name)=\(data.hexEncodedString())") }
func line(_ name: String, _ text: String) { print("\(name)=\(Data(text.utf8).hexEncodedString())") }

let creatorKey = try! Curve25519.Signing.PrivateKey(rawRepresentation: seed(0x11))
let memberKey = try! Curve25519.Signing.PrivateKey(rawRepresentation: seed(0x22))
let thirdKey = try! Curve25519.Signing.PrivateKey(rawRepresentation: seed(0x33))

// Fingerprints are SHA-256 of a Noise static key; any 32 bytes stand in for the key here.
let creatorFingerprint = seed(0xA1).sha256Hash().hexEncodedString()
let memberFingerprint = seed(0xA2).sha256Hash().hexEncodedString()
let thirdFingerprint = seed(0xA3).sha256Hash().hexEncodedString()

let longNickname = String(repeating: "é", count: 40) // 80 UTF-8 bytes, truncated to 64 by the roster
let members = [
    GroupMember(fingerprint: creatorFingerprint, signingKey: creatorKey.publicKey.rawRepresentation, nickname: "Marius"),
    GroupMember(fingerprint: memberFingerprint, signingKey: memberKey.publicKey.rawRepresentation, nickname: "Zoé 🐇"),
    GroupMember(fingerprint: thirdFingerprint, signingKey: thirdKey.publicKey.rawRepresentation, nickname: longNickname),
]
let groupID = Data((0..<16).map { UInt8(0xC0 + $0) })
let groupKey = Data((0..<32).map { UInt8($0 &* 7 &+ 3) })
let group = BitchatGroup(groupID: groupID, name: "Les Lapins d'Alice", epoch: 3, members: members, creatorFingerprint: creatorFingerprint)

line("creator_seed", seed(0x11))
line("member_seed", seed(0x22))
line("third_seed", seed(0x33))
line("creator_signing_key", creatorKey.publicKey.rawRepresentation)
line("member_signing_key", memberKey.publicKey.rawRepresentation)
line("third_signing_key", thirdKey.publicKey.rawRepresentation)
print("creator_fingerprint=\(creatorFingerprint)")
print("member_fingerprint=\(memberFingerprint)")
print("third_fingerprint=\(thirdFingerprint)")
line("long_nickname", longNickname)
line("group_id", groupID)
line("group_key", groupKey)
line("group_name", group.name)
print("epoch=\(group.epoch)")
print("group_peer_id=\(group.peerID.id)")

let rosterBlob = GroupRosterCoding.encode(members)!
line("roster", rosterBlob)
line("state_signing_content", GroupStatePayload.signingContent(groupID: groupID, epoch: group.epoch, key: groupKey, rosterBlob: rosterBlob, name: group.name))

let state = GroupStatePayload.makeSigned(group: group, key: groupKey) { try? creatorKey.signature(for: $0) }!
let statePayload = state.encode()!
line("state_signature", state.signature)
line("state_payload", statePayload)
precondition(GroupStatePayload.decode(statePayload)!.verifyCreatorSignature())

let messageID = "5F2B6C1E-9A0D-4E7B-8C3F-1D2E3F4A5B6C"
let content = "Rendez-vous à 18 h, près du pont 🌉"
let timestampMs: UInt64 = 1_797_000_000_123
line("message_id", messageID)
line("message_content", content)
print("message_timestamp_ms=\(timestampMs)")
line("message_sender_nickname", "Zoé 🐇")
line("message_signing_content", GroupCrypto.messageSigningContent(groupID: groupID, epoch: group.epoch, messageID: messageID, timestampMs: timestampMs, content: content))

var messageSignature = Data()
let envelopePayload = try! GroupCrypto.sealMessage(
    content: content,
    messageID: messageID,
    senderNickname: "Zoé 🐇",
    senderSigningKey: memberKey.publicKey.rawRepresentation,
    timestampMs: timestampMs,
    groupID: groupID,
    epoch: group.epoch,
    key: groupKey,
    sign: { data in
        messageSignature = try! memberKey.signature(for: data)
        return messageSignature
    }
)
let envelope = GroupMessageEnvelope.decode(envelopePayload)!
line("message_signature", messageSignature)
line("message_nonce", envelope.nonce)
line("message_envelope", envelopePayload)
let opened = try! GroupCrypto.openMessage(envelope, key: groupKey)
precondition(opened.content == content && opened.messageID == messageID)

// Removal notice: same roster without the third member, epoch + 1, all-zero key.
var rotated = group
rotated.epoch = 4
rotated.members = Array(members.prefix(2))
let notice = GroupStatePayload.makeSigned(group: rotated, key: Data(count: 32)) { try? creatorKey.signature(for: $0) }!
line("removal_signature", notice.signature)
line("removal_payload", notice.encode()!)

// The state a creator sends to a member back after 12 changes (epochs 4 to 15): same group, two
// members, another key.
var returned = rotated
returned.epoch = 15
let returnedKey = Data((0..<32).map { UInt8(truncatingIfNeeded: $0 &* 31 &+ 5) })
let update = GroupStatePayload.makeSigned(group: returned, key: returnedKey) { try? creatorKey.signature(for: $0) }!
precondition(GroupStatePayload.decode(update.encode()!)!.verifyCreatorSignature())
line("returned_key", returnedKey)
line("returned_payload", update.encode()!)
