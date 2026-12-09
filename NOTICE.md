# Notice

Meshmo est distribué sous GPL-3.0 (fichier `LICENSE`).

## Sources upstream

Les scripts de ce dépôt téléchargent et modifient :

- [bitchat-android](https://github.com/permissionlesstech/bitchat-android), GPL-3.0. Les patchs de `patches/android/` et les fichiers de `overlay/android/` sont des modifications de ce projet et suivent la même licence.
- [bitchat](https://github.com/permissionlesstech/bitchat) (iOS), dans le domaine public (Unlicense).

Les licences et notices des dépendances (Arti, swift-secp256k1, Swift Crypto et autres) restent intactes dans chaque checkout préparé.

Toute distribution d'un APK Meshmo doit être accompagnée de l'accès au code source correspondant : ce dépôt, `upstream.lock` et les sources upstream au commit indiqué.

## Réseau mesh LoRa (Reticulum et LXMF)

Les 2 apps embarquent, sans modifier leur code, [Reticulum](https://github.com/markqvist/Reticulum) (rns 1.6.2) et [LXMF](https://github.com/markqvist/LXMF) (1.3.2), de Mark Qvist. Ces 2 bibliothèques sont sous « Reticulum License » : licence MIT plus 2 interdictions d'usage (systèmes conçus pour nuire à des personnes, création de jeux de données d'entraînement d'IA). Le texte complet est dans `licenses/Reticulum-License.txt` et chaque app en contient une copie. Ces conditions s'appliquent à rns et LXMF, y compris dans Meshmo.

### Permission additionnelle (GPL-3.0, article 7)

Le titulaire des droits sur le code propre à Meshmo accorde la permission suivante : ce code peut être combiné avec rns et LXMF, et l'ensemble distribué, ces 2 bibliothèques restant soumises à la Reticulum License et non à la GPL-3.0. Quiconque modifie ce code peut étendre cette permission à sa version, sans y être obligé.

Le code propre à Meshmo comprend les patchs de `patches/`, les fichiers de `overlay/`, les scripts et les tests de ce dépôt.

- iPhone : bitchat iOS est dans le domaine public, la permission couvre donc toute l'app.
- Android : la permission ne couvre que le code propre à Meshmo. Le code de bitchat-android reste sous GPL-3.0, sans permission de ce type de la part de ses auteurs à ce jour.

### Autres composants du runtime

- iPhone : CPython 3.13 ([BeeWare Python-Apple-support](https://github.com/beeware/Python-Apple-support)), licence PSF, avec OpenSSL (Apache-2.0), libFFI, bzip2, XZ et mpdecimal ; cryptography (Apache-2.0 ou BSD-3-Clause), cffi (MIT), pycparser (BSD-3-Clause), pyserial (BSD-3-Clause). Versions et empreintes SHA-256 dans `overlay/ios-python/`. Les textes de licence sont copiés dans l'app (`python/lib`, dossiers `*.dist-info` de `python/app_packages`, `python/app/Reticulum-License.txt`).
- Android : CPython 3.11 fourni par [Chaquopy](https://chaquo.com/chaquopy/) 17.2.0 (Chaquopy sous MIT, CPython sous licence PSF), avec cryptography 42.0.8 (Apache-2.0 ou BSD-3-Clause), cffi 1.17.1 (MIT), pycparser (BSD-3-Clause), libffi (MIT) et pyserial 3.5 (BSD-3-Clause). Les textes de licence sont dans les dossiers `*.dist-info` embarqués dans l'APK.

## Police

L'écriture manuscrite de l'accueil utilise [Caveat](https://github.com/googlefonts/caveat) (Bold), sous licence SIL Open Font License 1.1. Le texte de la licence est dans `licenses/Caveat-OFL.txt`. Le fichier est embarqué tel quel dans les deux apps (`overlay/android/res/font/brand_caveat_bold.ttf`, `overlay/ios/Caveat-Bold.ttf`).

## Nom

« bitchat » désigne le projet upstream et apparaît ici uniquement pour le décrire. Meshmo n'est ni affilié à ses auteurs ni approuvé par eux.
