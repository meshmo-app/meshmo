# Meshmo

Meshmo est un client Android et iOS du réseau [bitchat](https://github.com/permissionlesstech/bitchat) : messagerie pair à pair par Bluetooth, avec Nostr en complément pour les échanges par Internet. Avec une antenne radio LoRa facultative (module [RNode](https://github.com/markqvist/RNode_Firmware), par exemple Heltec LoRa32 V4), les messages portent à plusieurs kilomètres par le réseau [Reticulum](https://reticulum.network/) et LXMF.

Ce dépôt ne contient pas de fork. Il contient une surcouche (thème, textes, identité d'installation, transport Reticulum, quelques correctifs) appliquée par script sur une version précise des sources officielles. Le réseau Bluetooth, les trames, la cryptographie et les formats QR de bitchat restent intacts, et les scripts refusent toute modification hors de ce périmètre. Les rares points d'accroche dans le code réseau de bitchat sont contrôlés par empreinte (voir « Vérifier »).

| Plateforme | Base upstream | Commit |
|---|---|---|
| Android | [bitchat-android](https://github.com/permissionlesstech/bitchat-android) `main` (retour à la MIT, tag local `meshmo-mit-3a474c78` en attendant la prochaine version) | `3a474c784df1f156839f91a592b8db377bdcbcee` |
| iOS | [bitchat](https://github.com/permissionlesstech/bitchat) `v1.8.0` | `30c58eee349e172b37f69faa2113c9d5f2c76c23` |

Version Meshmo : `1.0.0` (build 6). L'antenne a été ajoutée après la validation de ce build.

## État

Projet expérimental, aucune version publiée sur un store.

Version en cours : Bluetooth (bitchat) plus antenne (Reticulum/LXMF), sur les 2 plateformes.

- Messages privés par antenne, avec le même identifiant que par Bluetooth : 1 message reste 1 bulle quand les 2 réseaux le livrent.
- Échange automatique des adresses entre 2 Meshmo qui se croisent en Bluetooth : [docs/LXMF-ADDRESS-EXCHANGE.md](docs/LXMF-ADDRESS-EXCHANGE.md).
- Salon public « Plus loin », à portée radio directe : [docs/PUBLIC-ROOM-ANTENNA.md](docs/PUBLIC-ROOM-ANTENNA.md).
- Écrans « Antenne » (relier, état, code QR de l'adresse) ; textes dans [docs/ANTENNA-STRINGS.md](docs/ANTENNA-STRINGS.md).
- Réglages radio imposés pour l'Europe : 869,525 MHz, 250 kHz, SF 11, CR 4/5, 22 dBm au plus, 10 % de temps d'émission.

Vérifié le 2026-12-14 : tests Android et iOS (simulateur) au vert, bundle Android de sortie construit et signé. Vérifié le 2026-12-09 : tests Python, échanges entre pairs Python et avec le simulateur. Pas encore vérifié : vrais téléphones, vraies antennes, Bluetooth entre 2 téléphones avec ces ajouts.

Validations des builds précédents (Bluetooth seul) : [build 5](docs/VALIDATION-1.0.0-5.md), [build 6](docs/VALIDATION-1.0.0-6.md), et la matrice historique [INTEROPERABILITE.md](docs/INTEROPERABILITE.md).

## Contenu

```
brand.env        nom, version et identifiants d'installation
upstream.lock    dépôts, tags et commits upstream
overlay/         fichiers ajoutés (écrans, thème, textes, images, transport Reticulum/LXMF en Python, tests)
patches/         modifications des fichiers upstream, appliquées dans l'ordre de patches/*/series
scripts/         préparation, vérification, build
tests/           tests Python du renommage des textes et du transport Reticulum/LXMF
```

## Construire

Il faut Git et Python 3.9 ou plus récent. Les tests Python et `scripts/room_peer.py` demandent aussi les paquets `rns` 1.6.2 et `lxmf` 1.3.2. Par plateforme :

- Android : JDK 21, SDK Android 37, build-tools 37.0.0. Le JDK d'Android Studio est utilisé par défaut, `PASSMOT_JAVA_HOME` permet d'en choisir un autre. Python 3.13 doit être dans le `PATH` (`python3.13`) : Chaquopy s'en sert pour préparer le code de l'antenne.
- iOS : Xcode 26.5, iOS 16.0 minimum. La préparation télécharge CPython 3.13 (BeeWare) puis, avec pip, les paquets Reticulum/LXMF fixés dans `overlay/ios-python/`, vérifie leurs empreintes SHA-256 et les garde dans `build/cache/ios-python/`.

```sh
python3 -B -m unittest discover -s tests -v
./scripts/build-android.sh debug --source /chemin/vers/bitchat-android
./scripts/build-ios.sh --ios-target device
./scripts/build-ios.sh --ios-target simulator
```

Chaque build clone la version verrouillée dans un nouveau dossier `build/<plateforme>-*/source`, vérifie tag et commit, applique les patchs et la surcouche, puis compile. Un ancien dossier n'est jamais réutilisé ni effacé.

Les builds iOS sortent non signés. Sur appareil, la configuration par défaut est Release (réseau Bluetooth principal). Sur simulateur, c'est Debug, qui utilise chez bitchat un UUID de test distinct : ne pas s'en servir pour tester l'échange avec d'autres téléphones. La signature est décrite dans [docs/IDENTITE.md](docs/IDENTITE.md#signer-et-installer-sur-iphone).

Préparer et compiler séparément, ou partir d'un clone local :

```sh
python3 -B scripts/prepare.py android --source /chemin/vers/bitchat-android
python3 -B scripts/build.py android --prepared /chemin/vers/build/android-xxxx/source
```

Tant que bitchat-android n'a pas publié de version sous MIT, Android se prépare depuis un clone local qui porte le tag `meshmo-mit-3a474c78` : `git tag meshmo-mit-3a474c78 3a474c784df1f156839f91a592b8db377bdcbcee` dans ce clone, puis `--source`.

Si le clone SwiftPM échoue sur une connexion lente, `scripts/seed-ios-dependency.py <source préparée>` amorce un cache à partir de la révision exacte de `Package.resolved`, à passer ensuite avec `--swift-package-cache`.

## Vérifier

`scripts/verify.py` s'exécute à chaque préparation et à chaque build. Il échoue si :

- un fichier upstream est modifié hors de la liste autorisée, ou supprimé ;
- un fichier réseau, protocole ou crypto diffère du commit verrouillé, sauf les modifications contrôlées par empreinte avant et après patch (`patches/*/*-reviewed-hashes.json`, listées dans `scripts/protocol_inventory.py`) ;
- les versions de rns et LXMF ne sont pas celles attendues ;
- l'identité générée ne correspond pas à `brand.env` ;
- le projet iOS contient une autre phase de script que l'installation du runtime Python ;
- `provenance.json` manque à côté d'une source déjà préparée, ou un fichier préparé ne correspond plus à l'empreinte qui y est enregistrée.

Il refuse aussi de s'exécuter avec `python3 -O` ou `PYTHONOPTIMIZE`, qui désactiveraient ses contrôles.

À côté de chaque `source/`, la préparation écrit `provenance.json` (entrées, empreintes, outils, résultat), `protocol-inventory.json` et `upstream-diff.patch`.

```sh
python3 -B scripts/verify.py android build/android-xxxx/source
./scripts/test-android.sh build/android-xxxx/source
./scripts/test-ios.sh build/ios-xxxx/source IDENTIFIANT_SIMULATEUR
```

Salon public par antenne entre le simulateur et un pair Python local : lancer `python3 scripts/room_peer.py --port 47830`, puis relancer les tests avec `TEST_RUNNER_MESHMO_ROOM_PEER=47830`. Le pair publie un message signé toutes les 3 secondes et attend 5 minutes la réponse du simulateur : le lancer une fois les tests compilés. Sans cette variable, `BrandRoomLoopbackTests` est ignoré.

## Suivre bitchat

Essai du 2026-11-03, sur les versions verrouillées et les séries de patches de cette date (25 patches iOS et 23 patches Android, contre 31 patches iOS et 27 patches Android au 2026-12-14) :

- Sur la branche principale de bitchat (iOS `04995f6`, Android `998f168`, un changement après nos versions de chaque côté), les 25 patches iOS et les 23 patches Android s'appliquent sans conflit, et les deux apps compilent.
- Sur la version précédente (iOS `v1.7.1`, trois mois et environ 45 000 lignes modifiées avant `v1.8.0`), 13 patches iOS sur 25 ne s'appliquent plus. Une grosse version de bitchat demande donc de refaire environ la moitié des patches iOS. Android `v2.1.0` accepte les 23 patches.

## Version pour Google Play

`scripts/build-android.sh release` construit le bundle `app-release.aab` et le signe avec la clé d'envoi. La clé n'est jamais dans le dépôt : le fichier reste hors du dépôt (chemin dans `PASSMOT_UPLOAD_KEYSTORE`, sinon l'emplacement par défaut de `scripts/build.py`), et son mot de passe dans le trousseau macOS. Google Play garde la clé finale de l'app (signature par Google Play) ; perdre la clé d'envoi se répare en demandant une réinitialisation dans la Play Console.

## Limites

- Aucune distribution store ni mise à jour automatique.
- Les builds ne sont pas reproductibles bit pour bit, et la reconstruction sur une machine vierge n'a pas été testée.

## Licence

GPL-3.0, voir [LICENSE](LICENSE). bitchat-android est sous MIT, bitchat iOS est dans le domaine public (Unlicense). Reticulum et LXMF sont sous Reticulum License, avec une permission additionnelle pour le code propre à Meshmo. Détails dans [NOTICE.md](NOTICE.md).

Meshmo est un projet indépendant, sans lien avec les auteurs de bitchat ni avec ceux de Reticulum.
