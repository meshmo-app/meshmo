# Échange automatique d'adresse LXMF (v2)

Deux téléphones Meshmo qui ont une session Noise BitChat établie s'envoient leur adresse LXMF. Chacun peut ensuite écrire à l'autre par Reticulum/LXMF (LoRa) sans scanner de QR ni attendre une annonce radio.

La version 1 (82 octets, sans signature) est abandonnée avant toute sortie. Elle ne prouvait pas que l'expéditeur possédait la clé : une adresse LXMF est publique (annonces LoRa, salon « Plus loin »), donc un tiers à portée Bluetooth pouvait la revendiquer et détourner la conversation. Une app qui reçoit la version 1 l'ignore.

## Format dans la session Noise

Le texte clair Noise de BitChat est `[octet de type][données]`. Meshmo ajoute un type :

| Octets | Contenu |
|---|---|
| 1 | `0xFA`, type « adresse LXMF Meshmo » |
| 1 | version `0x02` |
| 16 | hash de la destination `lxmf.delivery` |
| 64 | clé publique RNS (X25519 puis Ed25519, comme `RNS.Identity.get_public_key()`) |
| 64 | signature Ed25519 de l'identité RNS (`RNS.Identity.sign`) |

Total : 146 octets, chiffrés par la session Noise comme un message privé.

La signature porte sur, dans cet ordre :

```
"meshmo-lxmf-bind-v2" (19 octets ASCII)
‖ clé statique Noise publique de l'expéditeur (32 octets)
‖ clé statique Noise publique du destinataire (32 octets)
‖ hash de la destination lxmf.delivery (16 octets)
```

Elle prouve que l'expéditeur possède l'identité RNS, et l'attache à cette session précise : copiée et renvoyée par un autre téléphone, elle ne vérifie plus, car la clé statique Noise de l'expéditeur a changé.

Les clients BitChat officiels ignorent ce type : Android (`NoisePayload.decode` rend `null`, le paquet est journalisé puis abandonné) et iOS (« Unknown noise payload type »). Aucun accusé de livraison n'est envoyé.

## Envoi

- Seulement dans une session Noise établie avec le pair (Bluetooth), jamais par Nostr.
- Pour chaque génération de session Noise (jeton de session), dès que la session est établie. L'identité LXMF est créée au 1er lancement de l'app et le code natif signe : l'échange se fait sans antenne, ni la sienne ni une antenne prêtée, et sans démarrer Python.
- Rien ne confirme l'arrivée, et le 1er envoi peut se perdre. L'adresse part donc 3 fois au plus (après 15 s, puis 60 s), et 2 fois au plus dès que celle du pair est arrivée. Le pair ignore les copies (réception, point 2).
- À la réception d'un échange valide, on répond si on n'a pas encore envoyé notre adresse dans cette génération.

## Réception

1. Longueur exacte (146), type `0xFA`, version `0x02`. Tout le reste est ignoré.
2. Au plus 1 échange traité par pair et par génération de session. Les suivants sont ignorés sans écrire nulle part.
3. Le hash doit être la destination `lxmf.delivery` de la clé publique.
4. La signature doit vérifier avec la moitié Ed25519 de la clé publique, sur le contexte ci-dessus, avec comme expéditeur la clé statique Noise **de la session qui a déchiffré le paquet** et comme destinataire notre propre clé statique Noise. Les étapes 3 et 4 sont vérifiées dans le code natif, puis à nouveau en Python par Reticulum quand le transport tourne. Python retient alors l'identité (`RNS.Identity.remember`), ce qui permet d'écrire au pair avant toute annonce LoRa.
5. L'adresse est liée à `contact_<empreinte>`, l'empreinte étant celle de la clé statique Noise qui a authentifié la session. Une nouvelle adresse pour le même contact remplace l'ancienne. Une adresse déjà liée à un autre contact est refusée, et l'app ne redirige jamais en silence vers ce contact (voir QR).
6. Conservation : la liaison reste en mémoire. Elle n'est enregistrée dans le stockage chiffré que pour un contact favori, vérifié par scan ou avec qui une conversation privée existe, et ce stockage est plafonné. Si le favori, le scan ou la conversation vient après l'échange, l'app l'enregistre à ce moment-là (contrôle toutes les 10 s au plus). Un téléphone ne garde donc pas la liste de toutes les personnes croisées.

## Vecteur de test (v2)

Produit avec rns 1.6.2. Les signatures Ed25519 de Reticulum sont déterministes, le paquet doit sortir à l'octet près ; une bibliothèque qui ajoute un aléa (CryptoKit) doit seulement produire une signature qui vérifie, et vérifier celle-ci.

| Champ | Valeur |
|---|---|
| clé privée RNS (64 octets) | `000102…3f` (octets 0x00 à 0x3f) |
| clé publique RNS | `8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7` |
| adresse LXMF | `fae321c442e3c9bdcd7a3e79d850e03c` |
| clé statique Noise de l'expéditeur | `404142434445464748494a4b4c4d4e4f505152535455565758595a5b5c5d5e5f` |
| clé statique Noise du destinataire | `606162636465666768696a6b6c6d6e6f707172737475767778797a7b7c7d7e7f` |
| signature | `4270f5382eb79127559ca217473dbb4e271470a42e02c9faceb0bfb594712af400db84ecc432f5a148a4fb87717992951336331e3117bf7658d02c39e7e31008` |

Paquet complet, 146 octets :

```
fa02fae321c442e3c9bdcd7a3e79d850e03c8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd74270f5382eb79127559ca217473dbb4e271470a42e02c9faceb0bfb594712af400db84ecc432f5a148a4fb87717992951336331e3117bf7658d02c39e7e31008
```

Le même paquet reçu dans une session dont la clé statique distante n'est pas `4041…5f` doit être refusé.

## QR

`meshmo://lxmf?d=<32 hex>&k=<128 hex>`. Le hash doit correspondre à la clé (`MeshmoLxmfAddressCodec.parseQr`).

L'écran Antenne montre ce code (« Montrer mon code ») et le lit (« Scanner un code »). Une adresse scannée n'est rattachée à aucune identité BitChat : elle ouvre sa propre conversation `lxmf_<adresse>`. Si un contact Bluetooth porte déjà cette adresse, l'app l'indique à l'utilisateur (« Cette adresse est liée à <nom> ») au lieu d'ouvrir ce contact sans prévenir. Sa clé publique est gardée dans les préférences chiffrées de Meshmo et redonnée à Reticulum à chaque démarrage, parce qu'aucun échange Bluetooth ne viendra la renvoyer.

## Code

- `overlay/android/java/brand/MeshmoLxmfExchange.kt` : identité et signature (`MeshmoLxmfIdentity`), format, QR, règle « une fois par génération », envoi et réception.
- `overlay/android/java/brand/BrandAntenna.kt` et `MeshmoLxmf.acceptScanned` : écrans du code QR et rattachement d'une adresse scannée.
- `overlay/android/python/meshmo_lxmf.py` : `sign_exchange` (signature de référence pour les tests), `exchange_verify`, `exchange_matches`, `remember_exchange`, `Peer.accept_signed_exchange`, `Peer.accept_exchange` (QR et salon).
- `patches/android/0030-lxmf-address-exchange.patch` : interception de `0xFA` dans `mesh/MessageHandler.kt` et envoi de texte clair déjà encodé dans `mesh/BluetoothMeshService.kt`. Empreintes revues dans `0030-reviewed-hashes.json`.

## Limites

- L'envoi passe par le Bluetooth. Un échange reçu par Wi-Fi Aware est accepté, mais la réponse ne part que si une session Bluetooth existe avec ce pair.
- L'adresse est envoyée à tout pair avec qui une session Noise s'établit, y compris des clients BitChat qui l'ignorent. Elle n'a rien de secret : elle est de toute façon annoncée sur LoRa dès que le téléphone utilise une antenne.
