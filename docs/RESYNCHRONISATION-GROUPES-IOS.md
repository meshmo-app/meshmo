# Retour dans un groupe, version iPhone

Correctif du 2026-12-25, branche locale `fix/ios-resynchronisation-groupes`, base `39169e5`. Le pendant Android est la branche `fix/resynchronisation-groupes` (`982aaa9`).

## Comportement

L'état d'un groupe réunit son nom, sa liste de membres, son numéro de version et sa clé. bitchat iOS ne l'envoie qu'aux membres connectés au moment d'un changement. Une personne absente gardait donc une ancienne clé et ne lisait plus rien à son retour.

- À chaque nouvelle session chiffrée avec un membre, l'iPhone qui a créé le groupe envoie une fois l'état actuel. Il ne le renvoie dans la même session que si le groupe change.
- L'envoi demande un membre connecté directement, dont l'empreinte et la clé de signature sont celles de la liste, et qui n'est pas bloqué.
- Après un départ volontaire, seule une invitation plus récente que le départ ramène le groupe. Une mise à jour ne suffit plus.
- Après une exclusion, tout état plus récent qui contient de nouveau la personne la ramène. Le créateur a dû la réinviter pour qu'il existe.
- Un état venant d'un créateur bloqué est ignoré.
- Un changement que l'iPhone ne parvient pas à signer est annulé, au lieu de rester enregistré chez lui seul.
- Les messages ne sont jamais renvoyés.

Le protocole ne change pas. L'état voyage dans la mise à jour de clé existante (`0x07`), signée par le créateur et transportée par la session Noise. Les appareils sans ce correctif savent déjà la lire.

La mémoire des groupes quittés est dans le trousseau, limitée à 200 groupes. Elle contient l'identifiant du groupe, l'empreinte du créateur, le numéro de version et la raison du départ. « Tout effacer » la supprime.

## État du groupe et historique

Ce correctif rend l'état actuel, pas les messages manqués. Un message chiffré avec une clé jamais reçue reste illisible. Un message actuel arrivé avant l'état est ignoré et n'est pas relu ensuite, sauf si le réseau le présente une nouvelle fois.

## Limites

- Seule la personne qui a créé le groupe peut remettre un membre à jour, et il faut que les 2 téléphones soient à portée directe.
- Une personne exclue pendant son absence n'est pas prévenue à son retour. Elle garde l'ancien groupe à l'écran, sans recevoir la nouvelle clé.
- Le créateur n'est pas prévenu d'un départ. Pour réinviter la personne, il doit d'abord la retirer avec `/group remove @pseudo`, puis l'inviter. Aucun écran ne propose de retirer un membre, et Android n'a pas cette commande.
- Les groupes quittés avant l'installation de cette version ne sont pas mémorisés.
- Un créateur Android ne remet les membres à jour que si le correctif Android est aussi installé.

## Séance sur téléphones

### Matériel

- 3 téléphones à portée, dont au moins 1 iPhone et 1 Android. Le troisième sert à faire changer le groupe pendant l'absence du deuxième.
- Cette branche sur les iPhone, et la branche Android pour les essais où Android crée le groupe. Installer par-dessus la version présente garde les données.
- Uniquement des groupes de test. Wi-Fi et données mobiles coupés, Bluetooth actif, app ouverte sur les 3 téléphones.

A crée le groupe, B s'absente, C fait changer le groupe. « Absent » veut dire Bluetooth coupé dans les réglages du système, pas seulement dans le centre de contrôle.

Pour chaque essai, noter le résultat, l'heure, les modèles et la liste affichée dans « Membres et invitations » sur chaque téléphone.

### Essais

1. **Absence et 12 changements.** A est un iPhone.
   1. A crée le groupe avec B et C. Chacun envoie 1 message.
   2. Couper le Bluetooth de B.
   3. Dans le groupe, A écrit `/group remove @pseudo-de-C`, puis réinvite C. Répéter 6 fois, soit 12 changements.
   4. A envoie « pendant ». Rallumer le Bluetooth de B et attendre 1 minute au plus.
   5. A envoie « après ». B le lit 1 seule fois et voit la même liste que A. « pendant » peut manquer chez B.
2. **Longue absence.** Refaire l'essai 1 en laissant B éteint au moins 1 nuit. Aucun délai n'est codé pour les groupes. Les 30 jours sont couverts par les tests automatiques.
3. **Départ volontaire.** B quitte le groupe. A retire puis réinvite C. Couper et rallumer le Bluetooth de B, 3 fois. Le groupe ne réapparaît pas chez B, et aucune annonce d'arrivée ne s'affiche.
4. **Retour après un départ.** A retire B, puis l'invite. Le groupe revient chez B avec 1 seule annonce.
5. **Exclusion puis réinvitation.** A retire B, présent. Le groupe disparaît chez B. Couper et rallumer le Bluetooth de B, le groupe reste absent. A réinvite B, le groupe revient et les nouveaux messages se lisent.
6. **Exclusion pendant une absence.** B absent, A le retire. B revient, A envoie un message. B ne le lit pas.
7. **Redémarrages.** Refaire les essais 1 et 3 en fermant puis rouvrant l'app de A et de B avant la reconnexion. Refaire l'essai 3 en redémarrant le téléphone de B.
8. **Reconnexions répétées.** Couper et rallumer le Bluetooth de B 10 fois. Aucun message ni aucune annonce en double, et pas d'échauffement ni de baisse de batterie inhabituelle après 15 minutes côte à côte.
9. **Blocage.** A bloque B, puis retire et réinvite C. B ne lit plus les nouveaux messages. A débloque B, puis coupe et rallume le Bluetooth de B, qui lit de nouveau. Dans l'autre sens, B bloque A et ne reçoit plus d'état de sa part.
10. **Android crée le groupe.** A est un Android avec son correctif, B un iPhone. Couper B, A invite une nouvelle personne, B revient et lit les nouveaux messages. Refaire l'essai 3 dans cette configuration, une nouvelle invitation remplaçant le retrait de C.
11. **iPhone crée, Android absent.** Refaire les essais 1 et 3 avec un Android comme B.
12. **« Tout effacer ».** Sur A, effacer les données, puis créer un nouveau groupe avec B et refaire l'étape d'absence de l'essai 1. Le retour doit fonctionner sans relancer l'app.

### Arrêt de la séance

Un seul de ces cas suffit à refuser l'intégration : un groupe quitté qui revient sans invitation, une personne exclue ou bloquée qui lit un nouveau message, un message affiché 2 fois, ou un membre revenu depuis plus de 2 minutes à portée du créateur qui ne lit toujours rien.

## Tests automatiques

- `overlay/ios-tests/BrandGroupSyncTests.swift` contient 23 scénarios. Ils couvrent 30 jours d'absence avec 12 changements, le départ, l'exclusion et la réinvitation, les redémarrages, 20 reconnexions, les états répétés ou dans le désordre, les blocages, « Tout effacer » et un créateur Android.
- 2 de ces scénarios passent par le vrai service Bluetooth de bitchat et ses vraies sessions chiffrées, sans radio.
- Les octets signés par Android sont relus par le code iPhone, et l'inverse. `tests/group-vectors/main.swift` et `MeshmoGroupProtocolTest.kt` produisent ces octets.
- `scripts/test-ios.sh` et `scripts/test-android.sh` lancent ces tests avec les autres.

Aucun de ces tests ne remplace la séance sur téléphones, car ils n'utilisent pas la radio.
