# Échange automatique d'adresse LXMF (v1)

Deux téléphones Meshmo qui ont une session Noise BitChat établie s'envoient leur adresse LXMF. Chacun peut ensuite écrire à l'autre par Reticulum/LXMF (LoRa) sans scanner de QR ni attendre une annonce radio.

## Format dans la session Noise

Le texte clair Noise de BitChat est `[octet de type][données]`. Meshmo ajoute un type :

| Octets | Contenu |
|---|---|
| 1 | `0xFA`, type « adresse LXMF Meshmo » |
| 1 | version `0x01` |
| 16 | hash de la destination `lxmf.delivery` |
| 64 | clé publique RNS (X25519 puis Ed25519, comme `RNS.Identity.get_public_key()`) |

Total : 82 octets, chiffrés par la session Noise comme un message privé.

Les clients BitChat officiels ignorent ce type : Android (`NoisePayload.decode` rend `null`, le paquet est journalisé puis abandonné) et iOS (« Unknown noise payload type »). Aucun accusé de livraison n'est envoyé.

## Envoi

- Seulement dans une session Noise établie avec le pair (Bluetooth), jamais par Nostr.
- Une fois par génération de session Noise (jeton de session), quand notre identité LXMF existe (transport démarré) et que la session est établie.
- À la réception d'un échange valide, on répond une fois si on n'a pas encore envoyé notre adresse dans cette génération.

## Réception

1. Longueur exacte (82), type `0xFA`, version `0x01`.
2. Le hash doit être la destination `lxmf.delivery` de la clé publique : vérifié en Kotlin, puis en Python par Reticulum quand le transport tourne. Python retient alors l'identité (`RNS.Identity.remember`), ce qui permet d'écrire au pair avant toute annonce LoRa : le premier envoi part en paquet opportuniste, sans chemin.
3. L'adresse est liée à `contact_<empreinte>`, l'empreinte étant celle de la clé statique Noise qui a authentifié la session. Une nouvelle adresse pour le même contact remplace l'ancienne. Une adresse déjà liée à un autre contact est refusée.

## QR

`meshmo://lxmf?d=<32 hex>&k=<128 hex>`. Le hash doit correspondre à la clé (`MeshmoLxmfAddressCodec.parseQr`).

L'écran Antenne montre ce code (« Montrer mon code ») et le lit (« Scanner un code »). Une adresse scannée n'est rattachée à aucune identité BitChat : elle ouvre sa propre conversation `lxmf_<adresse>`, sauf si un contact la porte déjà. Sa clé publique est gardée dans les préférences chiffrées de Meshmo et redonnée à Reticulum à chaque démarrage, parce qu'aucun échange Bluetooth ne viendra la renvoyer.

## Code

- `overlay/android/java/brand/MeshmoLxmfExchange.kt` : format, QR, règle « une fois par génération », envoi et réception.
- `overlay/android/java/brand/BrandAntenna.kt` et `MeshmoLxmf.acceptScanned` : écrans du code QR et rattachement d'une adresse scannée.
- `overlay/android/python/meshmo_lxmf.py` : `exchange_matches`, `remember_exchange`, `Peer.accept_exchange`.
- `patches/android/0030-lxmf-address-exchange.patch` : interception de `0xFA` dans `mesh/MessageHandler.kt` et envoi de texte clair déjà encodé dans `mesh/BluetoothMeshService.kt`. Empreintes revues dans `0030-reviewed-hashes.json`.

## Limites

- L'envoi passe par le Bluetooth. Un échange reçu par Wi-Fi Aware est accepté, mais la réponse ne part que si une session Bluetooth existe avec ce pair.
- L'adresse est envoyée à tout pair avec qui une session Noise s'établit, y compris des clients BitChat qui l'ignorent. Elle n'a rien de secret : elle est de toute façon annoncée sur LoRa.
