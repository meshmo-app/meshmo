# Salon public par antenne « Plus loin » (v1)

Un salon public unique, porté par l'antenne. Tout téléphone Meshmo dont l'antenne est à portée radio directe lit et écrit dedans. Il complète « Autour de moi », qui reste en Bluetooth.

## Transport

- Destination Reticulum de type `PLAIN`, application `meshmo`, aspects `room`, `v1`. Son hash est `40a5bd9dd8bf2d99949b97ec06fcbb50` (rns 1.6.2).
- Un message est 1 paquet Reticulum de type DATA envoyé à cette destination, sans lien ni preuve de livraison.
- Reticulum ne relaie pas les paquets `PLAIN` : un paquet qui a fait plus de 1 saut est rejeté (`Transport.py`). La portée est donc celle de l'antenne, en direct, même quand les messages privés passent par plusieurs antennes (`ANTENNA-RELAY.md`). Aucun relais applicatif en v1.
- Le salon est public : le contenu part en clair, comme le salon Bluetooth de BitChat. Chaque message est signé par son auteur.

## Format du message

Entiers en gros-boutiste. Taille maximale du paquet : 464 octets (`RNS.Packet.PLAIN_MDU`).

| Octets | Contenu |
|---|---|
| 1 | version `0x01` |
| 16 | identifiant du message (UUID, octets bruts) |
| 8 | horodatage de l'auteur, millisecondes depuis 1970 |
| 64 | clé publique RNS de l'auteur (X25519 puis Ed25519, `RNS.Identity.get_public_key()`) |
| 1 | longueur N du pseudo, 0 à 24 |
| N | pseudo en UTF-8 |
| reste | texte en UTF-8, 1 à 240 octets |
| 64 | signature Ed25519 de l'auteur sur `"meshmo-room-v1"` suivi de tous les octets précédents |

L'adresse LXMF de l'auteur n'est pas transmise : elle se calcule depuis la clé publique (destination `lxmf.delivery`).

## Envoi

- Seulement quand l'antenne est en ligne et que l'adresse LXMF est prête.
- Le texte est limité à 240 octets UTF-8. Au-delà, l'app refuse l'envoi et le dit, elle ne coupe pas le message.
- Pseudo tronqué à 24 octets sans couper un caractère.
- Texte seul : ni photo, ni fichier, ni voix dans ce salon.
- L'antenne applique la limite légale de temps d'émission (10 %), et l'app vérifie au démarrage que l'antenne a bien accepté cette limite (voir « Radio »). En plus, l'app n'envoie pas plus de 1 message toutes les 30 secondes dans ce salon : un message plein occupe environ 3 secondes d'antenne (SF 11, 250 kHz), et 30 secondes gardent le salon sous 10 % même sans l'antenne. Pendant l'attente, l'envoi est désactivé avec un texte qui le dit.

## Réception

Un message est accepté seulement si :

1. la version est `0x01` et les longueurs sont cohérentes ;
2. la signature est valide pour la clé publique jointe ;
3. son identifiant n'a pas déjà été vu (mémoire des 1000 derniers) ;
4. son horodatage n'a pas plus de 10 minutes de retard sur l'heure de réception (un message ancien rejoué est refusé, même sorti de la mémoire des identifiants) ;
5. son auteur n'est pas bloqué, et n'a pas dépassé 10 messages par minute ;
6. le salon entier n'a pas reçu plus de 30 messages dans la dernière minute, tous auteurs confondus (une clé neuve ne coûte rien, la limite par auteur seule se contourne).

L'horodatage sert à l'affichage. Une date dans le futur est ramenée à l'heure de réception.

Affichage du pseudo : les caractères invisibles ou de mise en forme (catégorie Unicode Cf, dont U+200B et les contrôles bidirectionnels comme U+202E) sont retirés. Si le pseudo ainsi nettoyé est égal, sans tenir compte de la casse, au tien ou au nom d'un de tes contacts, il est suivi des 4 premiers caractères de l'adresse de l'auteur, par exemple « Léa (fae3) ».

L'identité de l'auteur est sa clé publique. Le pseudo n'est pas unique : 2 auteurs peuvent porter le même.

Depuis un message, on peut écrire en privé à son auteur par antenne : sa clé publique suffit à Reticulum pour lui adresser un message LXMF (même mécanisme que le code QR, conversation `lxmf_<adresse>`).

## Radio

Après la configuration de l'antenne, l'app relit les limites de temps d'émission renvoyées par l'antenne : 10 % sur la durée longue et 25 % sur la durée courte. Si l'antenne ne confirme pas ces 2 valeurs, l'app la considère comme hors service et n'émet pas. Même règle pour la puissance : au plus 22 dBm.

## Limites connues

- Portée directe seulement, pas de relais.
- Pas d'historique : on ne reçoit que ce qui est émis pendant qu'on écoute.
- Tout le monde à portée peut lire, y compris avec un autre logiciel Reticulum.
- Publier dans le salon révèle sa clé publique, donc son adresse LXMF, que l'antenne annonce déjà.

## Vecteur de test

Les 2 apps partagent ce vecteur dans leurs tests. Il est produit avec rns 1.6.2 (`RNS.Identity.from_bytes`, puis `meshmo_room.encode`) et recalculé à l'identique par le prototype de référence. Les signatures Ed25519 sont déterministes : le message encodé doit sortir octet pour octet. Prototype de référence : envoi et réception vérifiés entre 2 pairs Python le 2026-12-09 (messages de 180 et 400 octets reçus, message altéré refusé).

Entrées :

| Champ | Valeur |
|---|---|
| clé privée RNS (64 octets : X25519 puis graine Ed25519) | `000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f202122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f` |
| identifiant | `00112233-4455-6677-8899-AABBCCDDEEFF` |
| horodatage | `1796817600000` (2026-12-09 12:00:00 UTC) |
| pseudo | `Léa` (4 octets) |
| texte | `Quelqu’un m’entend ? 📡` (29 octets, apostrophes U+2019) |

Résultats :

| Champ | Valeur |
|---|---|
| clé publique (64 octets) | `8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7` |
| adresse LXMF dérivée (`lxmf.delivery`) | `fae321c442e3c9bdcd7a3e79d850e03c` |
| signature (64 octets) | `fd95d67d8f1563548c7e6fa84cad45f5e5b51cf6207487120da5fa2888e20232b59ad012faf7e1f310ba9c82162bf6d62527aceb312484c845454a2a588aa300` |

Message complet, 187 octets :

```
0100112233445566778899aabbccddeeff000001a25aacbe008f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7044cc3a9615175656c7175e28099756e206de28099656e74656e64203f20f09f93a1fd95d67d8f1563548c7e6fa84cad45f5e5b51cf6207487120da5fa2888e20232b59ad012faf7e1f310ba9c82162bf6d62527aceb312484c845454a2a588aa300
```

Découpage : `01` version, `00112233445566778899aabbccddeeff` identifiant, `000001a25aacbe00` horodatage, la clé publique, `04` longueur du pseudo, `4cc3a961` pseudo, `5175…93a1` texte, puis la signature sur `"meshmo-room-v1"` suivi des 123 octets qui la précèdent.

Tests qui l'utilisent : `tests/test_meshmo_room.py` (encodage, décodage, adresse) et `overlay/android/test/brand/MeshmoRoomTest.kt` (découpage, adresse dérivée en Kotlin).
