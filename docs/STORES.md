# Dossier des stores

Tout ce qu'il faut saisir dans App Store Connect et la Play Console pour Meshmo 1.0.0. Les textes respectent les limites de caractères de chaque champ (vérifiées par script le 2026-12-09, après l'ajout des antennes). Rien n'est encore envoyé.

## Liens

| Champ | Valeur |
|---|---|
| Site (marketing) | https://meshmo.app |
| Assistance (support) | https://meshmo.app/aide/ (anglais : /en/help/) |
| Confidentialité | https://meshmo.app/confidentialite/ (anglais : /en/privacy/) |
| Conditions | https://meshmo.app/conditions/ (anglais : /en/terms/) |
| E-mail de contact | contact@meshmo.app |
| Copyright | 2026 Marius Farashi |

Le site et l'adresse e-mail doivent être en ligne avant l'envoi : Apple et Google ouvrent ces liens pendant la validation.

## App Store, fiche en français

- **Nom** (30) : Meshmo
- **Sous-titre** (30) : Messagerie sans réseau
- **Catégorie** : Réseaux sociaux, secondaire Utilitaires
- **Texte promotionnel** (170) : Festival, montagne, zone blanche, coupure. Tes messages passent de téléphone en téléphone, et bien plus loin avec une antenne. Sans compte, sans numéro.
- **Mots-clés** (100) : bluetooth,hors ligne,sans internet,antenne,lora,chiffré,festival,zone blanche,randonnée,privé
- **Description** :

> Meshmo est une messagerie qui marche sans réseau. Tes messages passent de téléphone en téléphone, par Bluetooth, même sans Internet ni réseau mobile.
>
> Pour les moments où ça coince : un festival où le réseau sature, le métro, une zone blanche, une coupure. Les téléphones autour de toi prennent le relais, jusqu'à 7 fois, pour que ton message aille plus loin.
>
> PAS DE COMPTE
> Ni numéro de téléphone, ni adresse e-mail, ni serveur. Tu choisis juste un nom, que tu peux changer quand tu veux.
>
> CHIFFRÉ DE BOUT EN BOUT
> Les messages privés voyagent scellés. Les téléphones qui les relaient ne peuvent pas les lire.
>
> LES SALONS
> « Autour de moi » réunit les personnes à portée de Bluetooth. Par Internet, les salons du quartier, de la ville ou de la région permettent de parler aux gens de la zone sans montrer où tu es exactement.
>
> PLUS LOIN AVEC UNE ANTENNE
> Relie une petite antenne radio à ton téléphone, en Bluetooth : tes messages portent alors à plusieurs kilomètres, toujours sans Internet. Les messages privés passent par l'antenne quand la personne n'est plus à portée de Bluetooth, et le salon « Plus loin » réunit toutes les antennes Meshmo à portée. L'antenne est un boîtier vendu à part, Meshmo fonctionne très bien sans.
>
> TOUT EFFACER EN UN GESTE
> Trois appuis rapides sur le logo effacent tout de suite les messages, les clés et ton identité.
>
> COMPATIBLE BITCHAT
> Meshmo est une version francophone de bitchat, un logiciel libre. Tu peux écrire aux personnes qui utilisent bitchat.
>
> Meshmo ne garantit pas qu'un message arrive : il ne voyage que s'il y a des téléphones ou des antennes pour le relayer. Ce n'est pas un service d'urgence.

## App Store, fiche en anglais

- **Name** (30): Meshmo
- **Subtitle** (30): Messages without a network
- **Promotional text** (170): Festivals, mountains, dead zones, outages. Your messages pass from phone to phone, and much further with an antenna. No account, no phone number.
- **Keywords** (100): bluetooth,offline,no internet,mesh,lora,antenna,encrypted,festival,hiking,private,chat
- **Description**:

> Meshmo is a messenger that works without a network. Your messages pass from phone to phone over Bluetooth, even without the Internet or a mobile network.
>
> For the moments when things jam: a festival where the network is saturated, the subway, a dead zone, an outage. The phones around you take over, up to 7 times, so your message goes further.
>
> NO ACCOUNT
> No phone number, no email address, no server. You just pick a name, which you can change any time.
>
> END-TO-END ENCRYPTED
> Private messages travel sealed. The phones relaying them cannot read them.
>
> ROOMS
> "Around me" gathers the people within Bluetooth range. Over the Internet, neighborhood, city and region rooms let you talk with people in the area without showing exactly where you are.
>
> FURTHER WITH AN ANTENNA
> Link a small radio antenna to your phone over Bluetooth and your messages reach several kilometres, still without the Internet. Private messages go through the antenna when the other person is out of Bluetooth range, and the "Farther away" room gathers every Meshmo antenna in range. The antenna is a small device sold separately; Meshmo works fine without one.
>
> ERASE EVERYTHING IN ONE GESTURE
> Three quick taps on the logo instantly erase messages, keys and your identity.
>
> WORKS WITH BITCHAT
> Meshmo is a French-speaking take on bitchat, a free and open-source app. You can write to people who use bitchat.
>
> Meshmo does not guarantee that a message arrives: it only travels when there are phones or antennas to relay it. It is not an emergency service.

## Google Play, fiche

| Champ | Français | Anglais |
|---|---|---|
| Titre (30) | Meshmo, messages sans réseau | Meshmo, offline messenger |
| Description courte (80) | Messages sans Internet, par Bluetooth ou antenne radio. Sans compte. | Messages without the Internet, over Bluetooth or radio antenna. No account. |
| Description complète | celle de l'App Store | celle de l'App Store |
| Catégorie | Communication | Communication |

Visuel en vedette (1024 × 500) : les deux mains qui se passent le billet, sur ivoire, avec « Le réseau, c’est nous. » à gauche. À produire à partir de `public/og.png` du site.

## Confidentialité, App Store (étiquette « App Privacy »)

Réponse proposée : **Données non collectées.**

Pourquoi : Meshmo n'a aucun serveur, aucune mesure d'audience et aucune publicité. Le nom, les clés et l'historique restent sur le téléphone. Les messages privés sont chiffrés de bout en bout.

Point à confirmer avant l'envoi : les messages des salons par Internet partent vers des relais Nostr publics, gérés par des tiers, avec le code de la zone choisie (pas la position exacte). C'est l'utilisateur qui publie volontairement, et ni Meshmo ni un partenaire n'y accède. D'après la définition d'Apple (collecte = données accessibles au développeur ou à ses partenaires au-delà du traitement immédiat), cela reste « non collecté ». À comparer avec l'étiquette de bitchat sur l'App Store, qui fonctionne pareil (non vérifié).

Antennes : les messages partent par radio vers les autres antennes, jamais vers un serveur Meshmo. Un message du salon « Plus loin » est diffusé en clair (salon public) et signé par la clé de son auteur ; un message privé par antenne est chiffré de bout en bout. Rien n'est accessible au développeur : la réponse « Données non collectées » ne change pas.

## Sécurité des données, Google Play (« Data safety »)

| Question | Réponse |
|---|---|
| L'app collecte-t-elle ou partage-t-elle des données ? | Non |
| Les données sont-elles chiffrées en transit ? | Oui |
| L'utilisateur peut-il demander la suppression ? | Oui, « Tout effacer » dans l'app |

Même nuance que pour Apple : un message de salon ou une photo envoyée par l'utilisateur est un partage qu'il déclenche lui-même, que Google ne compte pas comme « partage de données ».

## Questionnaire d'âge

| Question | Réponse |
|---|---|
| Contenu généré par les utilisateurs, échanges sans modération centrale | Oui |
| Discussions avec des inconnus | Oui |
| Partage de position | Approximative, à la demande (salons de zone) |
| Achats, publicité, jeux d'argent, violence, contenu sexuel | Non |

Résultat attendu : 17+ chez Apple (messagerie ouverte), une classification décidée par l'IARC chez Google. Le classement de bitchat sur l'App Store est à vérifier pour comparaison.

## Règle 1.2 d'Apple (contenu des utilisateurs)

| Exigence | Dans Meshmo |
|---|---|
| Bloquer une personne | Oui, liste des personnes (iPhone) et actions d'un message (Android). Par antenne, « Bloquer » sur chaque message du salon « Plus loin » et des conversations privées. Réglages, « Personnes bloquées » pour tout débloquer |
| Signaler un contenu | Réglages, « Aide et signalement », qui ouvre la page Aide du site avec l'e-mail de contact |
| Contact visible dans l'app | Réglages, « Écrire à l'équipe » |
| Règles d'utilisation | Réglages, « Conditions d'utilisation » |
| Filtre des contenus | Pas de filtre central possible sans serveur. Réponse : blocage local, filtre anti-spam (Android), et aucune donnée sur nos serveurs. bitchat est accepté avec le même modèle |

## Notes pour les testeurs d'Apple (App Review Information, en anglais)

> Meshmo is a Bluetooth mesh messenger with no accounts and no servers. Messages travel directly between nearby phones; there is no login and no demo account is needed.
>
> Testing with a single device: the "Around me" room and the private chats need a second phone running Meshmo or bitchat (bitchat is on the App Store). Internet rooms (neighborhood, city, region) work with a single device: on the home screen, tap "Around me", tap the room title, then pick a nearby area. Location permission is only used to compute the area code.
>
> A short video showing two phones exchanging messages without Internet is linked here: [lien de la vidéo].
>
> Optional antenna: Meshmo can pair over Bluetooth with an optional LoRa radio (an RNode device such as a Heltec LoRa32 V4, sold separately) to reach several kilometres. This uses the open Reticulum network: private messages go end-to-end encrypted through the antenna, and the "Farther away" room is public. Every feature works without the antenna; the antenna screens can be opened from Settings > Network > Antenna. The demo video shows two phones exchanging messages through antennas with Bluetooth out of range.
>
> Encryption: private messages use the Noise protocol over Bluetooth and Reticulum/LXMF over the antenna (end-to-end in both cases). The app is a client of the open bitchat network (public domain).
>
> Users can block people, and report abuse from Settings > Help and reporting, which links to https://meshmo.app/en/help/ and contact@meshmo.app.

## Vidéo de démonstration (60 à 90 secondes)

Pour les testeurs d'Apple, et pour Google (justification du service en arrière-plan). Filmer l'écran des deux téléphones côte à côte, mode avion activé puis Bluetooth rallumé, sans Internet.

1. Les deux téléphones en mode avion, Bluetooth activé. Ouvrir Meshmo sur les deux.
2. Sur l'iPhone, « Écrire », choisir l'Android dans la liste des personnes, envoyer « Je suis à l'entrée ».
3. Le message arrive sur l'Android. Répondre « Garde-moi une place ».
4. Ouvrir « Autour de moi » et envoyer un message public, qui apparaît sur l'autre téléphone.
5. Éteindre l'écran de l'Android, envoyer un message depuis l'iPhone : la notification arrive (service en arrière-plan).
6. Montrer les réglages : « Aide et signalement », « Conditions d'utilisation ».
7. Relier une antenne Heltec à chaque téléphone (écran Antenne), puis éloigner les téléphones hors de portée Bluetooth (autre pièce ou autre bâtiment).
8. Envoyer un message privé : l’icône d’antenne et 2 coches apparaissent sous le texte.
9. Écrire dans le salon « Plus loin », le message apparaît sur l'autre téléphone.
10. Trois appuis sur le logo : tout est effacé.

Mettre la vidéo en ligne en « non répertoriée » (YouTube ou lien privé) et coller le lien dans les deux consoles.

## Captures d'écran

| Store | Taille | Nombre |
|---|---|---|
| App Store, iPhone 6,9 pouces | 1320 × 2868 | 3 à 10 |
| Google Play, téléphone | 1080 × 1920 ou plus | 2 à 8 |

Écrans retenus, avec un contenu fictif (prénoms fictifs) :

1. Accueil : trois conversations, « Autour de moi » et « Plus loin », « Antenne reliée · longue portée ».
2. Une conversation privée avec Léa, par Bluetooth, chiffrée de bout en bout.
3. Le salon « Autour de moi » avec quelques messages.
4. L'écran Antenne reliée (batterie, réglages radio, temps d'émission, adresse longue portée).
5. Une conversation privée avec Karim, l’icône d’antenne et 2 coches sous un message.
6. Le salon « Plus loin », par antenne.

Images finales (phrase sur fond forêt, capture dessous) : dossier local `meshmo-store/final/{ios,android}/{fr,en}/` (hors dépôt), produites par `meshmo-store/tools/compose.py` à partir des captures brutes de `meshmo-store/captures/`.

Sur iPhone, une capture de l'iPhone 17 Pro Max a directement la bonne taille. Les mêmes captures serviront à la section « l'app en action » du site.

### Mode démo Android (captures)

Les captures Android se font avec un mode démo qui n'existe que dans les builds debug : des conversations fictives (Léa, Karim, Sami, Inès) en mémoire, en français ou en anglais selon la langue du téléphone. Il tourne dans un processus à part, où l'app ne démarre ni Bluetooth, ni Nostr, ni Tor, ni antenne, et où tout envoi est ignoré. Rien n'est écrit dans la base des messages.

Sur un émulateur neuf (Pixel 6, 1080 × 2400), mode avion activé :

```sh
./scripts/build-android.sh debug
adb install -r <dossier du build>/source/app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
adb root   # image « Google APIs », sans Play Store
adb shell "setprop persist.sys.locale fr-FR; setprop ctl.restart zygote"   # ou en-US
adb shell am start -n app.meshmo/com.bitchat.android.brand.demo.BrandDemoActivity
```

Les 6 écrans s'ouvrent ensuite par la navigation normale : accueil, conversation avec Léa, « Autour de moi », Antenne (ligne « Antenne reliée » de l'accueil), conversation avec Karim, « Plus loin ». Pour changer de langue : nouvelle langue du téléphone, puis relancer la démo. La langue propre à l'app (`cmd locale set-app-locales`) ne suffit pas : les textes de l'interface restent dans la langue du téléphone. Pour sortir du mode démo : `adb shell am force-stop app.meshmo`, puis `adb shell pm clear app.meshmo` pour effacer l'identité créée au premier lancement.

Barre d'état propre (12:00, batterie pleine) :

```sh
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command enter
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1200
adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false
adb shell am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4 -e mobile show -e level 4
adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false
adb exec-out screencap -p > 1-accueil.png
```

Pour garder la barre d'état standard (63 px, sans l'encoche du Pixel 6), désactiver les 2 surcouches de l'émulateur avant de capturer. L'émulateur les réactive à chaque démarrage à froid.

```sh
adb shell cmd overlay disable com.android.internal.emulation.pixel_6
adb shell cmd overlay disable com.android.systemui.emulation.pixel_6
```

Si la fenêtre « System UI isn't responding » s'affiche, choisir « Wait » et attendre qu'elle ne revienne plus avant de capturer.

Un build release ne contient ni l'écran de démo ni ses textes : le code est dans `app/src/debug`.

### Mode démo iOS (builds Debug seulement)

Le contenu fictif vient d'un mode démo compilé uniquement en Debug (`overlay/ios/BrandDemo.swift`, sous `#if DEBUG`) : un build Release n'en contient rien. Il ne s'active qu'avec un argument de lancement. Rien n'est émis (ni Bluetooth, ni Nostr, ni Tor, ni antenne), rien n'est écrit dans le trousseau ni dans l'historique chiffré. Le texte suit la langue de l'appareil (français ou anglais).

```sh
U=<identifiant du simulateur iPhone 17 Pro Max>
xcrun simctl status_bar $U override --time 9:41 --batteryState charged --batteryLevel 100 --cellularBars 4 --wifiBars 3
xcrun simctl ui $U appearance light
xcrun simctl install $U build/ios-xxxx/DerivedData-simulator-debug/Build/Products/Debug-iphonesimulator/bitchat.app
SIMCTL_CHILD_CI=1 xcrun simctl launch $U app.meshmo -MeshmoDemo YES -MeshmoDemoScreen 1 -AppleLanguages "(fr)" -AppleLocale fr_FR
xcrun simctl io $U screenshot 1-accueil.png
```

- `-MeshmoDemoScreen` ouvre directement l'écran 1 à 6 de la liste ci-dessus ; relancer l'app (`simctl terminate`) entre deux écrans.
- En anglais : `-AppleLanguages "(en)" -AppleLocale en_US`.
- `SIMCTL_CHILD_CI=1` évite la demande d'autorisation des notifications, que le simulateur ne permet pas de fermer sans toucher l'écran.
- Pour l'heure en 24 h en français, si le simulateur hérite du format 12 h du Mac : `xcrun simctl spawn $U defaults delete -g AppleICUForce12HourTime`.

## Autorisations Android à déclarer dans la Play Console

Ces autorisations viennent de bitchat (on ne touche pas au manifeste réseau). Google demande une justification pour chacune, parfois avec vidéo.

| Autorisation | Justification à donner | Risque de refus |
|---|---|---|
| Services en avant-plan `connectedDevice`, `dataSync`, `location` | Garder la connexion Bluetooth avec les téléphones proches pour recevoir les messages écran éteint | Moyen : déclarer chaque type, vidéo demandée |
| `ACCESS_BACKGROUND_LOCATION` | Sur Android 10 et 11, la recherche Bluetooth en arrière-plan exige cette autorisation | Élevé : Google refuse souvent. À vérifier si bitchat l'a fait accepter, sinon envisager de la retirer pour les versions récentes d'Android |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Messagerie sans serveur : sans cette exemption, le système coupe la réception | Moyen : autorisation réservée à certains usages |
| `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO` | Choisir une photo à envoyer | Moyen : Google préfère le sélecteur de photos du système |

## Démarches avant l'envoi

| Démarche | Où | Délai |
|---|---|---|
| Déclaration de chiffrement (ANSSI), pour la France | App Store Connect, conformité à l'export | Meshmo 1.0.0 avec Reticulum/LXMF déclaré et accepté le 2026-12-13 (dossier 36079515, qui remplace le 35824395). Distribution possible en France et dans l'UE à partir du 2027-01-13, ailleurs après le classement grand public |
| Statut de professionnel ou particulier (DSA) | App Store Connect et Play Console | Quelques minutes |
| Groupe d'apps `group.app.meshmo` | developer.apple.com | Quelques minutes, débloque l'identifiant définitif |
| Clé de signature Android et signature par Google Play | Mac, puis Play Console | Une heure |
| Test fermé Google Play, 12 testeurs pendant 14 jours (obligatoire : le compte Play est personnel) | Play Console | 3 à 4 semaines |
| Bêta TestFlight (jusqu'à 10 000 testeurs par lien public) | App Store Connect | 1 à 2 jours de validation de la bêta |
| Site en ligne, e-mail contact@meshmo.app actif | Cloudflare | Une heure |
