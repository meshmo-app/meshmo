# Design de Passmot : état des lieux et proposition

Document de travail du 2026-10-30. Il part du code upstream verrouillé (Android v2.2.0, iOS v1.8.0), de l'app installée sur le Galaxy A15 et de la direction artistique retenue (palette forêt, abricot, ivoire ; papier découpé, mains et billets ; logo « passage ouvert »). Rien ici n'est appliqué : c'est une base de discussion.

Objectif en une phrase : qu'une personne qui installe Passmot comprenne en 30 secondes qu'elle peut écrire aux gens autour d'elle, sans avoir à apprendre un vocabulaire.

## Choix retenu et approuvé (2026-10-30)

Trois pistes ont été maquettées : A (bitchat simplifié, salon public en écran principal), B (messagerie classique, sobre) et C (même structure que B, marque en avant). Retenu :

- **Accueil : piste C.** L'app s'ouvre sur une liste de conversations. Bandeau forêt arrondi en haut, avec sur une même ligne le logo, un titre façon affiche (« On se retrouve. », police d'affichage grasse) et le bouton réglages, puis une carte abricot « 3 personnes à portée » qui ouvre le salon public. Liste « Mes conversations », illustration papier dans l'état vide, bouton « Écrire » forêt en bas à droite.
- **Écrans de conversation : piste B.** En-tête clair (retour, avatar, nom, « Chiffré de bout en bout · à portée »), bulles abricot à droite pour soi, blanches bordées à gauche pour les autres, coins 20 avec une pointe de 6, saisie « + », champ, envoi. Le salon public suit le même modèle, avec le nom au-dessus des bulles et le rappel « visibles par tous les téléphones à portée ».

Cela tranche la décision 1 de la section 6 (liste de conversations) et la police de titres pour l'accueil (une fonte d'affichage grasse ; Bricolage Grotesque dans les maquettes, à confirmer). Les autres décisions restent ouvertes.

## 1. Ce qui rend bitchat compliqué au premier abord

Constat, pas reproche : bitchat est pensé pour un public qui aime le terminal. Passmot vise l'inverse.

### Esthétique terminal

- Police monospace partout (Geist Mono sur Android, police système monospace sur iOS en mode « matrix », qui est le mode par défaut). Les 33 fichiers d'interface Android y font appel directement.
- Lignes de chat au format IRC sur iOS : `<@nom#a1b2> message [19:13:42]`. Messages système en `* italique gris *`.
- En-tête : `Passmot/ @anon3479`, avec le `/` et le `@` imposés. Le nom de l'app sert de bouton « à propos » et un triple appui dessus propose d'effacer toutes les données.
- Textes tout en minuscules, en-têtes de section en capitales (« CONNECTIVITY », « DANGER ZONE »), interrupteurs texte ON/OFF à la place des boutons système.
- Commandes `/` : 12 à 15 selon la plateforme (`/msg`, `/who`, `/hug`, `/slap`, `/pay`, `/group`, `/ping`, `/trace`, `/drop`, `/j`...). Sur Android, créer ou rejoindre un `#salon` nommé n'est possible qu'avec `/j`. Sur iOS, les groupes chiffrés ne se créent qu'avec `/group`.
- Identifiants hexadécimaux visibles : suffixes `#a1b2` derrière les noms, empreintes en hexadécimal groupé.

### Vocabulaire

Dans les chaînes de l'interface : « mesh » (32 occurrences Android, 42 iOS), « relay », « peer », « geohash », « Tor », « Nostr », « bridge », « teleport », « gateway », « rendezvous cell », « proof of work », « fingerprint », « handshake », « cashu ecash token », « wss:// », « .onion ». Plusieurs textes sont codés en dur en anglais hors des fichiers de traduction (descriptions des permissions Android, réponses des commandes, « Live push-to-talk »).

### Premier lancement

- Android : un écran unique et long (slogan « The sidegroup chat », notre bloc d'accueil, carte « Your Privacy is Protected », puis 6 cartes de permissions : appareils à proximité, position précise, Wi-Fi Aware, position en arrière-plan, notifications, optimisation de batterie), un bouton « Grant Permissions », puis jusqu'à 4 écrans de vérification (position en arrière-plan, Bluetooth, services de localisation, batterie). Aucun choix de nom : l'app attribue `anon` + 4 chiffres.
- iOS : aucun accueil. Écran de lancement encore en « bitchat » vert sur noir en Menlo, demande Bluetooth, demande notifications, puis la timeline `#mesh` vide. Même nom aléatoire.
- Dans les 2 cas, le premier écran utile est vide, avec un texte d'aide en anglais (« you're on #mesh », « tap bitchat/ for help »).

### Écran principal

- Tout tient dans une seule timeline publique, avec les conversations, les personnes, les salons et les groupes rangés dans une feuille « Network » / « people » de 4 sections.
- L'en-tête cumule jusqu'à 8 éléments : logo, `/`, `@`, nom éditable, enveloppe, notes de lieu, badge de canal (« mesh » ou `#u4pruy`), compteur de personnes.
- Les fonctions Internet (canaux par geohash avec globe 3D, Tor, relais Nostr, pont mesh, notes de lieu, paiements Cashu, preuve de travail, partage d'APK, panneau de debug) sont au même niveau que la messagerie Bluetooth.

### Ce qui est déjà en place côté Passmot

- Palette forêt/abricot/ivoire sur les 2 plateformes (patch `0001`, `BrandTheme`). Les mises en page ne changent pas.
- Bloc d'accueil avec `mains-transmission.png` dans l'écran de permissions Android et dans « À propos » sur iOS.
- Textes renommés (739 chaînes Android surchargées par `brand_strings.py`).
- Icône « passage ouvert ».

Couleurs qui contournent encore le thème : orange, rouge, vert, cyan, violet et jaune codés en dur (environ 50 occurrences iOS, 80 Android, surtout dans les écrans de vérification, de debug, de fichiers et l'en-tête).

## 2. Principes pour Passmot

1. **Une messagerie d'abord.** Les codes connus (liste de conversations, bulles, nom en haut, bouton « + » pour joindre) sont adoptés tels quels. On n'invente pas une grammaire.
2. **Le papier reste dans les illustrations.** Décision prise : pas de texture sous les messages. Les bulles sont plates, les illustrations en papier découpé habitent l'accueil, les états vides et l'aide.
3. **Le vocabulaire de la marque remplace le jargon.** « Mot », « billet », « de main en main », « à portée », « autour de moi ». Le mot « mesh » disparaît de l'interface courante.
4. **Les fonctions avancées existent mais se rangent.** Internet, Tor, relais, geohash, paiements, debug : un seul endroit, « Réglages avancés », replié.
5. **Lisible par tout le monde.** Grandes tailles, contraste, tailles dynamiques, cibles tactiles de 44 pt, lecteurs d'écran. Exigences déjà retenues.
6. **Rien ne change dans le protocole.** Tout ce qui suit touche l'interface et les textes. Les dossiers verrouillés par `protocol_inventory.py` restent intacts.

## 3. Proposition, écran par écran

### 3.1 Fondations : typographie et couleurs

- **Corps de texte** : police humaniste, pas monospace. Le plus simple et le plus lisible : police système (Roboto sur Android, SF sur iOS), déjà optimisée pour les tailles dynamiques. La monospace reste réservée aux empreintes et aux identifiants techniques.
- **Titres** : une police d'affichage grasse, dans l'esprit du « On se retrouve. » des affiches, pour les écrans d'accueil et les états vides. À choisir et à embarquer (1 seule fonte, 2 graisses maximum). Décision à prendre.
- **Tailles** : corps 16 sp/pt minimum (14 aujourd'hui), noms 16 semi-gras, heure 12 en tertiaire.
- **Couleurs** : tout passe par les jetons `BrandTheme`. Correspondances :

| Usage | Clair | Sombre |
|---|---|---|
| Fond | ivoire `#F6F3EC` | forêt profonde `#102C23` |
| Texte | forêt `#17382D` | ivoire |
| Mes messages (fond de bulle) | abricot `#F3A46B` | abricot |
| Mes messages (texte) | forêt `#102C23` | forêt `#102C23` |
| Messages reçus (fond) | `#EDEAE2` | `#1D4032` |
| Accent (liens, boutons) | forêt `#174B3C` | vert clair `#8AC6A7` |
| Alerte | `#C8102E` | `#FF5A5F` |
| Privé (verrou, mention) | abricot foncé `#9C4F1D` | abricot |

L'abricot `#F3A46B` ne sert jamais pour du texte sur ivoire (contraste 2,1:1, insuffisant). Pour du texte, c'est `#9C4F1D`. Dans les salons publics, chaque personne garde sa couleur, prise dans 6 teintes de la famille forêt et abricot.

### 3.2 Premier lancement : 3 écrans

Remplace l'écran de permissions Android et l'absence d'accueil iOS. Même parcours sur les 2 plateformes.

1. **« Tes mots passent de main en main. »** Illustration `mains-transmission.png`. Une phrase : « Passmot envoie tes messages aux téléphones proches, par Bluetooth, même sans réseau. » Bouton « Commencer ».
2. **« Comment on t'appelle ? »** Illustration `papier-abricot.png` ou `billet-garde-place.png` en fond de champ. Champ de saisie avec un prénom ou un pseudo, aide : « Les personnes autour de toi verront ce nom. Tu peux le changer quand tu veux. » Un nom proposé si on passe (« Voyageur 42 » plutôt que `anon3479`). Bouton « Continuer ».
3. **« Pour parler autour de toi, il faut le Bluetooth. »** Illustration `main-accueillir.png`. 2 lignes, pas 6 cartes : « Appareils à proximité : pour voir les téléphones proches. » et, sur Android seulement, « Position : Android l'exige pour le Bluetooth. Passmot ne la lit pas et ne l'envoie nulle part. » Bouton « Activer ». Les demandes système s'enchaînent.

Le reste (position en arrière-plan, optimisation de batterie, notifications) n'est plus un écran bloquant : c'est une bannière dans l'app, « Pour rester joignable écran éteint, autorise Passmot en arrière-plan », avec un bouton et un « plus tard ».

Côté code : sur Android, on étend la machine d'états `OnboardingState` (comme prévu dans `BrandWelcome.kt`), on ne l'enveloppe pas. Sur iOS, un écran plein affiché une fois, piloté par une préférence.

### 3.3 Écran d'accueil : la messagerie

Aujourd'hui l'app s'ouvre sur la timeline publique vide. Proposition : s'ouvrir sur une **liste de conversations**, comme toute messagerie.

- **En-tête** : logo (2 bulles) à gauche, « Passmot » ou le nom choisi, bouton réglages à droite. Plus de `/`, plus de `@`, plus de triple appui caché : « Tout effacer » devient un bouton explicite dans les réglages, avec confirmation.
- **Carte « Autour de moi »** en haut, toujours présente : « 3 personnes à portée » (ou « Personne à portée pour l'instant »), appui pour ouvrir le salon public de proximité. C'est le `#mesh` actuel, renommé.
- **Conversations privées** en dessous, avec nom, dernier message, heure, pastille non lu. Vide au début, avec `main-offrir.png` et « Appuie sur une personne à portée pour lui écrire en privé. »
- **Personnes à portée** : onglet ou section accessible depuis la carte, remplace la feuille « Network ». Une ligne par personne : nom, point vert « à portée directe » ou gris « via un autre téléphone », bouton « Écrire ». Le suffixe `#a1b2` n'apparaît qu'en cas de doublon de nom, en gris.

Variante plus légère si on veut rester proche d'upstream : garder la timeline publique comme écran principal, mais avec l'en-tête simplifié, la carte « 3 personnes à portée » et la feuille « Network » retitrée « Autour de moi ». Moins de code, moins de clarté.

### 3.4 La conversation

- **Bulles** : les miennes en abricot à droite, les autres en surface claire à gauche, coins arrondis 16 avec une petite queue (jetons déjà présents dans `ChatVisualTokens.kt`). Pas de texture, pas de bord déchiré. L'écho du « billet » vient de la couleur, pas du décor.
- **Nom de l'expéditeur** au-dessus de la bulle dans les salons, absent en privé. Heure en petit, à droite, `19:13`.
- **Messages système** (« Léa est à portée », « connexion sécurisée établie ») centrés, en gris, sans `*` ni `//`.
- **Saisie** : « Écrire un mot… » en public, « Message privé à Léa » en privé. Un bouton « + » regroupe photo, fichier et vocal au lieu de 3 icônes visibles. Le micro reste visible quand le champ est vide (usage courant).
- **Commandes `/`** : conservées pour compatibilité, mais la boîte de suggestions ne s'ouvre que si on tape `/`. Les réponses sont traduites. `/slap` et `/hug` restent, en français (« fait un câlin à », « lance une truite à »). Rien n'exige une commande : rejoindre un salon nommé et créer un groupe ont un bouton.
- **État vide d'un salon public** : `main-accueillir.png` et « Personne n'a encore écrit ici. Les mots envoyés ici sont visibles par tous les téléphones à portée. »
- **Mention de confidentialité** en privé : une ligne discrète « Chiffré de bout en bout » quand la session est établie, « Connexion en cours » sinon, avec un appui qui ouvre la vérification.

### 3.5 Vérification et sécurité

- « Vérifier » devient « Se reconnaître » : l'écran QR garde ses 2 faces, « Montrer mon code » et « Scanner le code d'un ami », en plein écran, logo au centre du QR.
- L'écran d'empreintes garde l'hexadécimal (c'est la seule chose à comparer) mais explique en une phrase : « Si ces 2 suites sont identiques sur vos 2 téléphones, personne ne s'est glissé entre vous. » Bouton « C'est bien lui, c'est bien elle ».

### 3.6 Réglages

Deux niveaux.

- **Réglages** : nom, apparence (système, clair, sombre), langue, rester actif en arrière-plan, notifications (masquer l'aperçu), aide, à propos, tout effacer.
- **Réglages avancés**, repliés avec une phrase « Pour les usages particuliers. L'app fonctionne sans. » : fonctions Internet (canaux par zone, Tor, relais, pont), paiements, preuve de travail, filtre anti-spam, partage de l'app par hotspot, outils de diagnostic.

« À propos » accueille `symbole-entraide.png`, le texte sur bitchat et la licence GPL, à la place des cartes « Offline Communication / E2E / No Tracking ».

### 3.7 Détails de marque à corriger tout de suite

- Écran de lancement iOS : « bitchat » vert sur noir en Menlo. À remplacer par le logo sur fond ivoire (sombre : fond forêt).
- 4 chaînes iOS parlent encore de bitchat (« tap bitchat/ for help », « bitchatters nearby », note du triple appui, lien de partage `bitchat://geohash`). Ce dernier doit rester tel quel : c'est le format du réseau.
- Textes anglais codés en dur : à traduire via des ressources.
- Notification « 👥 bitchatters nearby! » devient « Quelqu'un est à portée ».

### 3.8 Illustrations : où et comment

| Fichier | Emplacement |
|---|---|
| `mains-transmission.png` | accueil écran 1, « à propos » |
| `papier-abricot.png`, `billet-garde-place.png` | accueil écran 2 (choix du nom) |
| `main-accueillir.png` | accueil écran 3, état vide d'un salon |
| `main-offrir.png` | état vide des conversations privées |
| `symbole-entraide.png` | « à propos », bannière de l'organisation GitHub |
| `papier-ivoire.png` | fond d'une aide contextuelle ou d'une bannière |
| affiches `communication-*.png` | communication externe seulement |

Les masters font 1024 à 1536 px de côté et pèsent lourd. Il faudra des exports par densité (Android `drawable-xxhdpi` et suivants, iOS 2x/3x), en WebP ou PNG optimisé, découpés à la zone utile. `symbole-entraide.png` a un fond noir lumineux qui ne tient pas sur ivoire : à retravailler ou à réserver au mode sombre.

## 4. Contraintes de la surcouche

Chaque changement est un patch sur l'upstream verrouillé, et `verify.py` refuse tout fichier hors liste. Trois conséquences :

- **Petits patchs, gros effet d'abord.** Typographie, jetons de couleur, textes et icônes se changent dans 3 ou 4 fichiers par plateforme (`Typography.kt`, `ChatVisualTokens.kt`, `BrandTheme.kt`, `Font+Bitchat.swift`, `Theme.swift`) et dans les chaînes déjà surchargées. C'est le meilleur rapport effet/maintenance.
- **Les nouveaux écrans vont dans l'overlay**, pas dans des patchs : accueil, liste de conversations, réglages avancés sont des fichiers à nous, raccordés par un patch de quelques lignes. L'allowlist de `verify.py` s'élargit à ces fichiers, jamais aux dossiers protocole.
- **La refonte de l'écran principal est le point coûteux.** `ChatScreen.kt`, `ChatHeader.kt`, `MeshPeerListSheet.kt` (2 000 lignes), `ContentView.swift`, `ContentSheetViews.swift` évoluent souvent upstream. Les patcher en profondeur rend chaque mise à jour upstream plus longue. La variante légère du 3.3 limite ce coût ; la liste de conversations en écran d'accueil le double.

Ordre de grandeur : les 3 premières phases ci-dessous touchent environ 15 fichiers upstream par plateforme, contre 7 Android et 12 iOS aujourd'hui.

## 5. Phases proposées

| Phase | Contenu | Effet visible |
|---|---|---|
| 1. Sobre | police humaniste, tailles, couleurs codées en dur ramenées aux jetons, textes français sans jargon, placeholders, écran de lancement iOS, fonctions avancées repliées, « tout effacer » explicite | l'app ressemble déjà à une messagerie, sans toucher aux écrans |
| 2. Accueil | 3 écrans de premier lancement, choix du nom, bannières à la place des écrans bloquants, états vides illustrés | une personne nouvelle comprend l'app seule |
| 3. Messagerie | bulles, carte « Autour de moi », feuille « Network » refondue ou liste de conversations, bouton « + », boutons pour salons et groupes | l'usage quotidien ressemble à ce que les gens connaissent |
| 4. Finitions | exports d'illustrations par densité, revue sur appareils (Galaxy A15, iPhone), contraste, tailles dynamiques, VoiceOver et TalkBack, mode sombre | prêt à montrer |

Chaque phase se termine par une compilation des 2 plateformes et une passe sur les 108 tests Android et 65 tests iOS.


### Avancement

Phase 1 faite le 2026-10-30 (patchs Android `0009` et iOS `0002`, tables de textes `overlay/android/copy.json` et `overlay/ios/copy.json`) :

- police système sans-serif à la place de la monospace, tailles un cran plus grandes sur Android ;
- bulles Android : abricot plein pour ses messages, papier blanc bordé pour les autres ;
- logo Passmot dans l'en-tête Android, écran de lancement iOS avec le logo sur ivoire ;
- textes FR et EN sans jargon sur les écrans visibles (saisie, en-tête « à portée », accueil, notifications, effacement), restes « bitchat » corrigés sur iOS.

Reporté : couleurs codées en dur (phase 3, avec la refonte de la messagerie), textes des écrans de permissions Android (codés en dur dans des fichiers que `verify.py` garde identiques à upstream, à traiter avec le nouvel accueil en phase 2), fonctions avancées repliées et « tout effacer » explicite (phase 3, réglages).

Phase 2 faite le 2026-10-30 :

- Android : accueil en 4 étapes (bienvenue, conditions d'utilisation à accepter, choix du nom, Bluetooth) dans `overlay/android/java/brand/BrandWelcome.kt`. Le patch `0004` fait déléguer l'écran de permissions upstream à cet accueil, avec le même `onContinue` : machine d'états et demandes de permissions inchangées. Le nom choisi passe par `ChatViewModel.setNickname`.
- iOS : accueil plein écran au premier lancement (bienvenue, choix du nom) dans `overlay/ios/BrandOnboardingView.swift`, présenté une fois par le patch `0003`. Le nom passe par `AppChromeModel`.
- Textes FR des écrans de vérification Android (position en arrière-plan, Bluetooth, localisation, batterie).

Reporté : ces écrans de vérification restent des écrans séparés, pas des bannières, car leur enchaînement est dans `MainActivity.kt` que `verify.py` garde identique à upstream. Sur iOS, la demande Bluetooth du système peut apparaître avant l'accueil, car le Bluetooth démarre au lancement. Police d'affichage des titres : graisse système, en attendant le choix d'une fonte.

Phase 3 (accueil) faite le 2026-10-30 :

- L'app s'ouvre sur l'accueil de la piste C : bandeau forêt au bord de papier déchiré, logo et « On se retrouve. » sur la même ligne, réglages, carte abricot « N personnes à portée » qui ouvre le salon public, « Mes conversations » en cartes papier avec billets d'initiale, bouton « Écrire » qui ouvre la liste des personnes à portée.
- Android : `overlay/android/java/brand/BrandHome.kt`, branché par le patch `0010` dans `ChatScreen.kt` (le logo et le retour ramènent à l'accueil). Le logo bitchat de « À propos » est remplacé.
- iOS : `overlay/ios/BrandHome.swift`, branché par le patch `0004` dans `ContentView.swift` et `ContentHeaderView.swift`.
- Les cartes et billets sont ceux de `passmot-assets-interface-v2`, en 9-slice.

Phase 3 (conversations), 2026-10-31 :

- Android : en-têtes du salon et des conversations privées au style B (retour, billet ou pastille, nom, « Salon public · N personnes à portée » ou « Chiffré de bout en bout · à portée »), patch `0011`, `overlay/android/java/brand/BrandHeaders.kt`. Le nom et « Tout effacer » (avec confirmation) passent dans le menu réglages de l'accueil.
- iOS : messages en bulles (abricot à droite pour soi, papier blanc à gauche), nom au-dessus des messages des autres, heure courte, plus de `<@nom>` ni de crochets, notices système centrées. Patch `0005`, `overlay/ios/BrandMessageBubble.swift`.
- Carte « à portée » et billets abricot : la bordure texturée était plus orange que le centre. Les copies de la surcouche sont recolorées vers `#F3A46B` par `scripts/recolor_apricot.py` (le pack d'origine n'est pas modifié).

- iOS : en-têtes du salon et des conversations privées au style B, patch `0006`, `overlay/ios/BrandHeaders.swift`. Le nom et « Tout effacer » (confirmation existante) passent dans le menu réglages de l'accueil iOS. La légende de chiffrement au-dessus de la saisie n'est plus orange.

- Retours sur iPhone (2026-10-31) : l'app passe en clair uniquement sur iOS, et en clair par défaut sur Android (le sombre reste au choix dans les réglages Android), patches iOS `0007` et Android `0012`. Liste des personnes iOS au style « Autour de moi » (`overlay/ios/BrandPeopleList.swift`). Salon vide sans astérisques, boutons de saisie en vert forêt, textes de saisie sans jargon. Recalage abricot refait : chaque pixel est ramené vers `#F3A46B` en gardant 35 % de sa texture, ce qui supprime le cadre orange.

- Android : liste des personnes au style « Autour de moi » (`overlay/android/java/brand/BrandPeople.kt`, patch `0013`).

- Langue (2026-11-02) : l'app suit la langue du téléphone. Le français par défaut essayé un temps est retiré ; le patch iOS `0008` annule ce réglage sur les téléphones de test qui l'ont reçu. Les 199 textes Android sans traduction sont traduits dans `overlay/android/copy.json`. Le code reste en anglais : les textes qu'upstream écrit en dur en Kotlin (réponses aux commandes, blocage, notes de lieu, libellés QR et vocal) passent par des ressources lues via `BrandText` (patch `0014`). Les textes français qui gardaient du jargon anglais (mesh, geohash, chat, token, handshake, nostr…) sont réécrits, 24 sur Android et 83 sur iOS. Les actions /hug et /slap restent en anglais, car leur texte part aux autres téléphones, bitchat compris. Le renommage bitchat → Passmot oubliait le mot placé juste après un retour à la ligne, c'est corrigé.
- Textes de bitchat (2026-12-24) : chaque phrase commence par une majuscule, dans toutes les langues qui en ont. `sentence_case` (`scripts/brand_strings.py`) s'en charge à la construction, sauf pour les morceaux de phrase listés dans `FRAGMENT_KEYS`. En français et en anglais, les tirets longs et le vouvoiement sont réécrits dans les 2 `copy.json`.
- Bandeau d'alerte (2026-12-24, maquette A) : titre, conséquence et flèche, sous le papier déchiré. Sur iPhone, un appui affiche la fenêtre d'iOS qui rallume le Bluetooth, ou la page de Meshmo dans les réglages si l'accès est refusé. Sur Android, un appui affiche la demande d'activation du système.
- Carte « à portée » : papier abricot ramené exactement à `#F3A46B` (`scripts/recolor_apricot.py --keep 0`), seule la frange ivoire déchirée reste.
- Pseudos par défaut (`anonNNNN`) : silhouette à la place de l'initiale sur les billets.
- Conversations privées Android : plus de nom dans chaque bulle, patch `0015`.
- iOS : plus de cadenas devant chaque message, l'en-tête l'indique déjà. Messages vocaux et photos dans les mêmes bulles que le texte (les tiens à droite en abricot), sans nom dans les conversations privées. Patch `0009`.
- Accueil iOS : il liste toutes les conversations privées en cours, y compris avec les personnes à portée, comme Android. La conversation peut être rangée sous l'identifiant stable de la personne alors que la liste des personnes utilise l'identifiant temporaire ; l'accueil reprend le regroupement de bitchat (patch `0010`, `allChatRows`). 
- Accueil : marge gauche plus large sur la carte « à portée » ; silhouette aussi pour une personne dont le nom n'est pas encore connu ; un message vocal, une photo ou un fichier s'affichent comme tels dans la liste au lieu d'un chemin de fichier.

- Historique privé iOS (2026-11-02, à la demande de Marius) : bitchat iOS ne garde aucun message privé après fermeture, contrairement à bitchat Android. Passmot iOS copie le stockage Android (`ConversationRepository`, `ConversationStorageCipher`) dans `overlay/ios/BrandPrivateArchive.swift` : base SQLite `Application Support/passmot/private_conversations.db`, une ligne par message, le message seulement sous forme d'enveloppe AES-GCM (octet de version 1, nonce de 12 octets, chiffré, tag de 16 octets) authentifiée par `message:<id>`. La clé AES est dérivée dans la Secure Enclave (accord de clé P-256 puis HKDF-SHA256) ; le trousseau ne garde qu'un blob utilisable par la Secure Enclave de cet appareil, lisible après le premier déverrouillage. Sans Secure Enclave (simulateur), clé aléatoire de 256 bits dans le trousseau. Limites d'Android : 1 000 messages par conversation, 20 000 au total, 32 Mo de messages chiffrés. Un seul fil d'écriture, `secure_delete`, WAL. Les conversations sont rangées sous l'identifiant stable de la personne (clé Noise), restaurées au lancement avec leur état non lu. « Tout effacer » détruit d'abord la clé, puis vide et supprime la base. Patch iOS `0011`. C'est le seul écart volontaire au stockage d'upstream.
- Triple appui sur le logo de l'accueil : efface tout tout de suite, sans confirmation, sur Android et iOS (2026-11-02, à la demande de Marius). Le bouton « Tout effacer » des réglages garde sa confirmation.
- iOS : le retour d'une conversation privée ramène à l'accueil, comme sur Android (patch `0012`).
- Android : en-tête de conversation privée aligné sur iOS. Le cadenas de droite disparaît, un appui sur le billet ou le nom ouvre la vérification de sécurité, une croix à droite ramène à la liste des personnes (patch `0011`). Croix retirée le 2026-12-26, à la demande de Marius : elle doublait la flèche, qui ramène à l'accueil (patch `0055`).
- Retouches validées le 2026-11-02 (maquettes « Passmot retouches accueil ») :
  - Accueil version A : plus de papier derrière les conversations, une ligne fine entre chacune, à partir du nom.
  - Papier tenu par la main de l'accueil vide en abricot (`scripts/recolor_held_paper.py`), deux plateformes.
  - Bouton Écrire : crayon et texte à la même échelle (iOS crayon 18 pt, Android icône 18 dp et texte 17 sp).
  - Le bouton réglages ouvre directement les réglages, sur l'onglet Réglages. Le nom est en haut (`BrandSettings`), « Tout effacer » en bas, avec confirmation, sur les deux plateformes (Android patch `0021`, iOS patch `0013`). Pas de pseudo dans l'en-tête du salon, jugé trop chargé.
  - iOS : zone de saisie à la Signal, « + » rond, champ en pilule et bouton rond envoyer ou micro, en Liquid Glass sur iOS 26 (patch `0014`, `BrandComposerStyle.swift`).
  - iOS : la liste des personnes montre d'abord les conversations en ligne, puis hors ligne, puis les personnes à portée, comme Android (patch `0016`). Appui long sur une conversation : épingler, lu ou non lu, supprimer (patch `0015`, `BrandChatActions.swift`). L'épinglage est gardé par Passmot (`BrandPinnedChats.swift`) car bitchat iOS ne l'a pas ; pas de « masquer » sur iOS, il faudrait toucher aux notifications de bitchat.
  - Glissement à la Signal sur les conversations de l'accueil, deux plateformes : vers la droite « Non lu » ou « Lu » sur billet abricot, vers la gauche « Épingler » (billet forêt), « Masquer » (billet ivoire, Android seulement) et « Supprimer » (billet brique, `scripts/make_brick_note.py`), avec confirmation. Android reprend les actions de bitchat, sans patch (`BrandSwipe.kt`) ; iOS dans `BrandSwipeRow.swift`.
- Écran de confidentialité (app en arrière-plan) : iOS montre le logo et le nom Passmot sur fond forêt au lieu de « bitchat » (patch `0017`), toujours opaque. Android ne permet pas de dessiner cet écran (bitchat y interdit la capture) ; la tâche prend la couleur forêt pour que le système l'utilise à la place du blanc.
- Carte « à portée » de l'accueil remplacée par une pastille abricot compacte (maquette 4, 2026-11-03) : le bord déchiré du bandeau suffit comme effet papier. L’asset `passmot_carte_portee` a été retiré le 2026-12-24.
- Salon public sur l'accueil (2026-11-03, après plusieurs maquettes, Marius a préféré l'approche de bitchat) : sous les conversations, une section « Salons » avec une seule ligne, le salon public en cours, « Autour de moi » (réseau mesh, par Bluetooth) ou `#geohash` (par Internet), avec dernier message, heure, réseau et nombre de personnes. Dans le salon, le titre de l'en-tête ouvre le sélecteur de salons de bitchat (chevron à côté du titre ; Android patch `0011`, iOS patch `0019`), où l'on choisit quartier, ville, région, pays, lieux enregistrés et carte, et où l'on met un salon en favori. Les favoris restent ceux de bitchat. Pas de liste de salons ni d'onglets maison : jugés trop chargés pour un nouvel arrivant. Les favoris de bitchat suivent sous le salon en cours, avec une étoile. Le globe et le bouton des notes de lieu quittent l'en-tête du salon (Android patch `0011`, iOS patch `0020`) : le titre suffit, et seules les personnes restent à droite. iOS : tirer les messages vers le bas ferme le clavier, ce que bitchat ne permettait pas. « Autour de moi » reste toujours en tête des salons de l'accueil, puis le salon Internet ouvert s'il n'est pas en favori, puis les favoris. Le sélecteur de salons est refait au style Passmot (`BrandRoomsSheet`, Android patch `0020`, iOS patch `0021`) : Autour de moi, puis « Près de moi, par Internet » avec quartier, ville, région et pays, une étoile par ligne pour les favoris, puis « Mes favoris », puis le lieu choisi s'il n'est ni proche ni en favori, « Aller ailleurs » avec le code du lieu (geohash) et, sur Android, la carte, le salon de ta région en un geste sur iOS, et sur Android les notes de lieu, Tor et la coupure de la position. Il remplace entièrement le panneau de bitchat (2026-11-03, à la demande de Marius) ; l'étoile est le favori (bookmark) de bitchat. Sur iOS, un avertissement rouge rappelle quand Tor est coupé. Il demande la position à la première utilisation et renvoie aux Réglages en cas de refus. Chaque ligne indique la portée comme bitchat : ~10–50 m pour le Bluetooth, puis la largeur approximative de la zone (quartier ~1,2 km, ville ~4,9 km, région ~39,1 km, pays ~1 250 km), avec la même table que bitchat.
- Réglages au style Passmot (2026-11-03, maquette approuvée) : un écran à nous remplace la feuille Réglages/Infos de bitchat (`BrandSettingsView.swift`, iOS patch `0023` ; `BrandSettingsSheet.kt`, Android patch `0021`). Bandeau forêt au bord déchiré, cartes blanches, interrupteurs forêt : Moi (nom), Apparence ou Langue, Messages, Réseau (Tor, pont mesh sur iOS, arrière-plan et anti-spam sur Android), « Réglages avancés » (iOS : relais, notes de lieu, position, carte du réseau ; Android : preuve de travail, état de Tor, outils de diagnostic), Passmot (partage de l'app par Wi-Fi ou Quick Share sur Android, « Comment ça marche » qui remplace l'onglet Infos), puis « Tout effacer » avec confirmation. Mêmes préférences que bitchat, lues et écrites par les mêmes appels ; seul l'affichage change. Le thème Système/Clair/Sombre n'existe que sur Android : l'app iOS est forcée en clair, et le choix matrix/liquid glass de bitchat n'a pas de sens avec la palette Passmot. Le choix bulles/matrix d'Android n'est plus proposé (bulles). Risque pour les mises à jour de bitchat : moyen, un réglage ajouté par bitchat devra être ajouté ici. Sur l'accueil comme dans les réglages, le bandeau vert reste fixe et le contenu défile sous son bord déchiré, qui chevauche le vert d'un point pour qu'aucune ligne n'apparaisse entre les deux (2026-11-03). Ouvrir un salon depuis l'accueil fait glisser l'accueil vers la gauche pendant que le salon arrive par la droite, et le retour fait l'inverse (iOS patch `0024`, Android patch `0010`) ; sur iOS, glisser depuis le bord gauche du salon ramène aussi à l'accueil. Un bouton « i » à gauche de la roue crantée ouvre une page Infos au même style (`BrandInfosView`, `BrandInfosSheet`) : en haut « Le voyage d'un message », 6 cartes à faire glisser avec un dessin chacune (Bluetooth, relais, billet scellé, salons par zone, favoris, tout effacer), puis « Les questions qu'on se pose » qui s'ouvrent avec un tampon OUI ou NON et un dessin, puis les seuls symboles que montrent les écrans de Passmot, sur deux colonnes (maquette approuvée le 2026-11-03, `BrandInfos.swift`, `BrandInfoDrawing.kt`). Les dessins sont tracés en code. La carte 6 reproduit le bandeau de l'accueil, avec des cercles autour du logo, pour montrer où appuyer trois fois. Le titre de l'accueil devient « Passe le mot. » (« Pass the word. » en anglais), plus proche du nom de l'app que « On se retrouve. » (2026-11-03). « Comment ça marche » quitte les réglages.

- Identifiants de sortie (2026-11-03) : `fr.passmot.app` sur Android et iOS, App Group `group.fr.passmot.app`, schéma d'URL `passmot`. L'app installée avec l'ancien identifiant reste à côté, sans ses données.
- Couleurs codées en dur ramenées à la palette (2026-11-03) : rouge vers `#B3261E`, orange vers rouille, vert vers forêt, jaune et cyan vers rouille ou gris vert, violet et bleu vers forêt ou gris vert (iOS patch `0025`, Android patch `0023`). Sur Android elles suivent le clair et le sombre (`BrandColors`). Les écrans de diagnostic, la carte des lieux et les fichiers protégés (`Services/` sur iOS) gardent les leurs.
- Accessibilité (2026-11-03) : sur iOS, les textes de nos écrans suivent la taille de texte du téléphone (`Font.brand`), les titres du bandeau grandissent moins pour tenir sur une ligne, et les cartes Infos s'allongent avec leur texte. Sur Android, les tailles en `sp` le faisaient déjà. Les lecteurs d'écran annoncent le salon sélectionné, la langue choisie et les conversations épinglées ou masquées.

- Bouton « + » (2026-11-03) : sur iPhone, il ouvre un menu Photo et Appareil photo au lieu de cacher l'appareil derrière un appui long (patch `0026`). bitchat iPhone n'envoie pas de fichiers. Sur Android, un « + » rond à gauche du champ ouvre une feuille Photo, Appareil photo, Fichier (`BrandAttach.kt`, patch `0024`) ; l'icône appareil photo quitte le champ. Créer un groupe n'a pas de bouton : bitchat Android ne gère pas encore les groupes (demande ouverte bitchat-android #751), et un groupe créé sur iPhone y serait invisible.

- Mode sombre « graphite » (2026-11-03, maquette G approuvée après deux autres séries) : fond gris neutre `#1C1E1D`, cartes et bulles des autres `#2A2D2B`, bandeau forêt inchangé avec son bord clair, titres, bouton « Écrire » et mes bulles en abricot, interrupteurs et liens en menthe `#8AC6A7`, danger `#FF8A80`. Android : thème sombre de `BrandTheme.kt`, réglages et sélecteur de salons. iPhone : le blocage en clair est remplacé par un réglage Apparence (Système, Clair, Sombre) dans les réglages (patch `0027`, `BrandAppearanceModifier`), et nos écrans lisent des couleurs par rôle qui s'adaptent seules (`BrandColor`). L'écran de bienvenue reste en clair.
- Notifications discrètes (2026-12-27, à la demande de Marius) : Android a le même réglage que l’iPhone, « Masquer le contenu des notifications », dans Réglages, Messages. Il est activé au départ, et le redevient après « Tout effacer ». La notification ne garde alors ni le nom, ni le texte, ni le salon, ni les boutons Répondre et Marquer comme lu (patch `0056`, `BrandNotificationPrivacy.kt`).
- Pastille sur l’icône iPhone (2026-12-27, à la demande de Marius) : elle compte les conversations marquées non lues sur l’accueil, groupes compris, et non les messages (patch `0052`, `BrandBadge.swift`). Pas de réglage à nous : iOS et Android permettent déjà de la couper pour chaque app.

## 6. Décisions à prendre

1. Écran d'accueil : liste de conversations (vraie messagerie, plus de code) ou timeline publique simplifiée (plus proche d'upstream) ?
2. Police de titres : laquelle, et accepte-t-on d'embarquer une fonte ?
3. Nom à l'inscription : prénom encouragé, pseudo, ou nom proposé au hasard mais lisible ?
4. Commandes `/` : conservées et traduites (proposé) ou retirées des suggestions ?
5. Orthographe Passmot / Passemot / Passe-Mot, qui apparaîtra sur l'écran d'accueil.
6. Jusqu'où s'éloigner d'upstream : accepte-t-on des patchs plus lourds sur `ChatScreen` et `ContentView` ?

## Sources

- Code : `build/android-*/source/app/src/main/java/com/bitchat/android/{ui,onboarding}` et `build/ios-*/source/bitchat/{Views,Utils,Brand}`.
- Capture de l'app actuelle sur Galaxy A15, 2026-10-30.

- Préparation des stores (2026-11-04) : section « Aide » dans les réglages des deux apps (Aide et signalement, Écrire à l'équipe, Conditions d'utilisation), qui ouvre les pages de passmot.fr dans la langue du téléphone, pour la règle 1.2 d'Apple. Textes des demandes d'autorisation iPhone traduits et sans jargon (`InfoPlist.strings`). Version 1.0.0 (build 4). Fiches, questionnaires et démarches dans `docs/STORES.md`.

- Gestes de fermeture (2026-11-04) : sur iPhone, glisser depuis le bord gauche revient en arrière dans les réglages (rétabli malgré la barre de navigation masquée, `BrandGestures.swift`) et ferme une conversation privée comme la flèche retour (patch `0012`). Les feuilles (réglages, Infos, salons, conversations) se ferment en glissant vers le bas. Android le faisait déjà : feuilles qui glissent vers le bas et geste retour du système partout.

- Étape du nom (2026-11-05) : le pseudo s'écrit en direct sur la pancarte tenue par la main, en écriture manuscrite (police Caveat, voir `NOTICE.md`). Un nom long rétrécit puis passe sur 2 lignes. « Un pseudo au hasard » remplace « Plus tard » et propose un animal et un adjectif dans la langue de l'app, accordés en français (`BrandNicknames`). Le champ s'appelle « Pseudo », dans l'accueil comme dans les réglages. Laisser le champ vide garde le nom automatique, comme avant.

- Nom (2026-11-30) : l'app s'appelle Meshmo. Passmot est abandonné parce qu'une autre app dérivée de bitchat, « Passemot », se prononce pareil (recherche d’antériorité du 2026-11-25). Nom affiché, textes, liens (meshmo.app) et identifiants (`app.meshmo`, `group.app.meshmo`, schéma `meshmo`) changent ; le logo, les illustrations et les noms internes du code (clés de réglages, images `passmot_*`, commentaires) restent. Domaine retenu : meshmo.app (acheté le 2026-11-30), d’où les identifiants en domaine inversé `app.meshmo` et `group.app.meshmo`, les liens et l’adresse contact@meshmo.app. Le titre de l’accueil devient simplement « Meshmo », à la place de « Passe le mot. », trop proche de la marque PASS LE MOT.

- 4 choix de couleurs (2026-12-24, maquettes `couleurs` et `mode-sombre` approuvées) : réglage « Couleurs » sous « Thème », dans Réglages, Apparence. Un choix vaut pour le clair et le sombre, le thème décide lequel s’affiche. Meshmo reste le choix par défaut (ivoire et graphite), avec une icône de micro et d’envoi plus foncée en sombre. Le bandeau forêt et le papier déchiré ne changent jamais. Le contraste des textes, titres et gris dépasse 4,5:1 sur la page et les cartes, celui du texte et de l’heure des messages aussi sur les bulles, vérifié par `everyColorChoiceStaysReadable` sur Android et `testEveryColorChoiceStaysReadable` sur iPhone. Les lignes d’information des conversations prennent ces gris (texte moyen, heure pâle) et sont centrées sur les 2 apps. Valeurs dans `BrandColorChoice.kt` et `BrandColorChoice.swift`, à garder identiques.

| Choix | Fond clair | Fond sombre | Mes bulles |
|---|---|---|---|
| Meshmo | ivoire `#F6F3EC` | graphite `#1C1E1D` | abricot `#F3A46B` |
| Kraft | `#EDE0C9` | `#211B15` | forêt `#1F5A48` |
| Forêt | `#DDE9DF` | `#0E231C` | abricot |
| Bleu | `#DDE5EE` | `#1B2430` | abricot |
