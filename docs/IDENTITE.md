# Identité d'installation

Meshmo s'installe à côté de bitchat sans partager ses données, ses permissions ni ses identifiants système. Les identifiants réseau, eux, ne changent pas.

## Configuration

`brand.env` définit le nom affiché, la version, le numéro de build, l'application ID Android, le bundle ID iOS, l'App Group, le service de trousseau et le schéma d'URL iOS. Les identifiants suivent le domaine meshmo.app : `app.meshmo` pour l'app sur Android et iOS, `group.app.meshmo` pour l'App Group (2026-11-03). Changer un identifiant installe une autre app, sans les données de l'ancienne.

La palette est forêt `#174B3C`, abricot `#F3A46B` et ivoire `#F6F3EC`. Les écrans propres à Meshmo (accueil, en-têtes, bulles, zone de saisie, réglages) sont décrits dans [DESIGN.md](DESIGN.md). Quelques écrans upstream ont des couleurs en dur et ne suivent pas le thème.

## Android

| Élément | Traitement |
|---|---|
| applicationId, version | Lus dans `brand.env` |
| Namespace Kotlin | `com.bitchat.android` conservé (ce n'est pas l'identifiant d'installation) |
| Permission `FORCE_FINISH` | `${applicationId}.permission.FORCE_FINISH`, protection `signature` conservée |
| Actions, notifications, FileProvider | Préfixées par l'applicationId |
| Test hook | Action liée à l'applicationId, debug uniquement |
| Lien `bitchat://verify` | Meshmo ne déclare pas ce schéma auprès du système, le scanner interne reste upstream |
| Données | Bac à sable distinct, aucune migration depuis bitchat |
| Signature | Clé debug locale pour les APK de test. Le bundle Google Play (`scripts/build-android.sh release`) est signé avec la clé d'envoi, gardée hors du dépôt |

`MainActivity` et les coordinateurs de permissions restent identiques à upstream. L'écran d'explication des permissions délègue à l'accueil Meshmo en 3 étapes (patch `0004`), qui appelle le même `onContinue`. L'enchaînement et les demandes de permission restent ceux d'upstream.

### Téléchargement d'APK

bitchat-android peut télécharger ses propres mises à jour depuis GitHub. Meshmo désactive ce circuit :

- `DefaultApkDownloadSources.all` est vide, le téléchargement s'arrête avant tout accès réseau ;
- `GitHubReleaseClient` est désactivé avant lecture du cache, Tor ou HTTP ;
- `UniversalApkManager` et ses contrôles de signature restent upstream ;
- le certificat de release attendu se configure via `PASSMOT_RELEASE_CERT_SHA256`, jamais celui de bitchat.

Le partage de l'APK installé reste possible, sauf pour une installation en APK fractionnés.

## iOS

| Élément | Traitement |
|---|---|
| App, extension, tests | Bundle ID de `brand.env`, suffixes `.ShareExtension` et `.tests` |
| Équipe Apple | Équipe upstream retirée, champ vide |
| Signature | Désactivée dans les builds générés |
| App Group | `$(APP_GROUP_ID)` dans les entitlements, valeur Meshmo dans les xcconfig |
| Trousseau | Service configurable, pas de groupe de trousseau partagé |
| Extension | Échoue si l'App Group manque, au lieu de retomber sur `group.chat.bitchat` |
| Schéma d’URL | `meshmo`, seulement pour le signal local `share` |
| Textes | Nom remplacé dans les catalogues, clés, variables et mentions légales préservées |

`NetworkActivationService` reste upstream. `AppRuntime.start()` ne reçoit qu'une garde pour le mode démo des builds Debug (patch `0034`), toujours inactive en Release. L'aide Meshmo se trouve dans l'onglet d'informations.

## Signer et installer sur iPhone

Les scripts ne signent rien. Pour installer sur un appareil, il faut un compte développeur Apple avec des profils couvrant l'app, l'extension et l'App Group `group.app.meshmo` (ou celui choisi dans `brand.env`).

Depuis une source iOS préparée, avec `PASSMOT_TEAM_ID` défini :

```sh
xcodebuild -project bitchat.xcodeproj -scheme 'bitchat (iOS)' \
  -configuration Release -sdk iphoneos -destination 'generic/platform=iOS' \
  -derivedDataPath ../DerivedData-device-signed \
  -clonedSourcePackagesDirPath ../SourcePackages \
  -skipPackageUpdates -disableAutomaticPackageResolution \
  -onlyUsePackageVersionsFromResolvedFile \
  -allowProvisioningUpdates -allowProvisioningDeviceRegistration \
  CODE_SIGNING_ALLOWED=YES CODE_SIGNING_REQUIRED=YES \
  CODE_SIGN_STYLE=Automatic 'CODE_SIGN_IDENTITY=Apple Development' \
  DEVELOPMENT_TEAM="$PASSMOT_TEAM_ID" build
```

Vérifier ensuite `codesign --verify --deep --strict`, les entitlements de l'app et de l'extension, puis installer avec `PASSMOT_DEVICE_ID` défini :

```sh
xcrun devicectl device install app --device "$PASSMOT_DEVICE_ID" \
  ../DerivedData-device-signed/Build/Products/Release-iphoneos/bitchat.app
xcrun devicectl device process launch --device "$PASSMOT_DEVICE_ID" app.meshmo
```

Les certificats, profils et identifiants d'équipe ou d'appareil ne doivent jamais être commités.
