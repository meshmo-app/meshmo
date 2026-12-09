# Corrections de sécurité du 2026-12-10

Issues de 2 revues indépendantes (Android et iOS) du code mesh, `b9ac54b..a1887e3`. Chaque point s'applique aux 2 plateformes sauf mention. Les formats sont décrits dans `docs/LXMF-ADDRESS-EXCHANGE.md` (v2) et `docs/PUBLIC-ROOM-ANTENNA.md`.

## Élevé

1. **Échange d'adresse v2 signé.** Sans preuve de possession, un tiers à portée Bluetooth pouvait revendiquer l'adresse LXMF publique d'une autre personne et détourner ses messages. Passage au format v2 (146 octets, signature Ed25519 de l'identité RNS liée aux 2 clés statiques Noise). La v1 est ignorée. Vecteur de test commun dans la spec.
2. **Plus de redirection silencieuse.** Scanner un QR ou « Écrire en privé » depuis le salon, sur une adresse déjà liée à un contact, l'indique à l'utilisateur au lieu d'ouvrir ce contact.

## Moyen

3. **« Tout effacer » arrête vraiment Reticulum.** Plus aucune annonce de l'ancienne identité, plus aucun fichier recréé après l'effacement :
   - Android : une génération d'effacement que le démarrage vérifie avant d'enregistrer une identité, effacement refait après l'arrêt, `false` si l'arrêt n'a pas abouti, puis fin du processus comme le fait déjà l'arrêt de l'app.
   - iOS : commande `wipe` côté Python (interfaces détachées, destinations retirées, identités connues oubliées, nœud refusant toute commande), `link()` et `start()` bloqués jusqu'au prochain lancement.
4. **Ne pas garder tout le monde.** Les adresses reçues par échange restent en mémoire. Elles ne sont enregistrées que pour un favori ou un contact avec une conversation privée, dans la limite de 200.
5. **Limites de temps d'émission vérifiées.** Échec si l'antenne ne renvoie pas 10 % (long) et 25 % (court). iOS règle aussi la limite courte. Salon : 1 message toutes les 30 secondes au plus.

## Faible

6. Salon : plafond global de 30 messages par minute en réception, refus des messages de plus de 10 minutes, nettoyage des caractères Unicode Cf dans les pseudos et suffixe d'adresse en cas de ressemblance avec un nom connu.
7. Au plus 1 échange `0xFA` traité par pair et par génération de session.
8. Messages LXMF reçus : date future ramenée à l'heure de réception.
9. Android :
   - plus de demande d'appairage répétée dans la boucle de reconnexion ;
   - lien radio fermé si le démarrage échoue ;
   - conversations `lxmf_` blocables (liste par adresse LXMF).
10. iOS :
    - étiquette de route posée seulement après acceptation du message ;
    - `remember` mis en attente tant que Python n'a pas démarré ;
    - contrôle de flux `CMD_READY` ;
    - tolérance de ±100 Hz sur la fréquence relue ;
    - délai croissant entre 2 reconnexions ;
    - identifiant de restauration CoreBluetooth.

## Économie de temps d'émission

11. Un message privé qui tient dans 1 paquet part en mode opportuniste (1 paquet, sans lien), les autres en mode direct.

## Non retenu

- L'adresse LXMF est envoyée à tout pair Noise, ce qui relie l'identité Bluetooth à une adresse annoncée sur LoRa. C'est le prix de l'échange automatique choisi le 2026-12-09, et l'adresse est de toute façon diffusée par l'antenne.
