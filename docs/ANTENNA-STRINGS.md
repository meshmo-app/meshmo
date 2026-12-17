# Antenna screens: strings

Wording of the antenna screens, for reuse in the iOS app. Android keys live in
`overlay/android/res/values-fr/brand.xml` (French) and `overlay/android/res/values/brand.xml` (English).

French comes from the approved mockup unless the last column says "added": those lines cover
states the mockup does not draw (pairing in progress, errors, confirmation, QR pages).

`%1$d` and `%2$d` are whole numbers; `%%` is a literal percent sign.

| Key | French | English | Where | Source |
|---|---|---|---|---|
| `brand_antenna_home_linked` | Antenne reliée · longue portée | Antenna linked · long range | Home, card "Connexion de proximité" | mockup |
| `brand_antenna_title` | Antenne | Antenna | Sheet title, settings row, home card button | mockup |
| `brand_antenna_settings_hint` | Un petit boîtier radio pour parler plus loin, sans Internet. | A small radio box to talk farther, without the internet. | Settings, row "Antenne" | added |
| `brand_antenna_none_title` | Pas d’antenne Reticulum à proximité | No Reticulum antenna nearby | First time, status card (docs/ANTENNA-RELAY.md) | mockup |
| `brand_antenna_none_body` | Meshmo cherche en Bluetooth les Meshmo autour de toi qui ont une antenne Reticulum. Dès qu’il en trouve une, Plus loin s’ouvre tout seul. | Meshmo looks over Bluetooth for Meshmo users around you who have a Reticulum antenna. As soon as it finds one, Further opens by itself. | First time, status card | mockup |
| `brand_antenna_nearby_title` | Antenne Reticulum à proximité | Reticulum antenna nearby | First time, status card, a nearby antenna in use | added |
| `brand_antenna_nearby_body` | Tes messages Plus loin passent par l’antenne d’un Meshmo, %1$s. Tes messages privés restent chiffrés et cette personne ne peut pas les lire. | Your Further messages go through a Meshmo user’s antenna, %1$s. Your private messages stay encrypted: that person cannot read them. | First time, status card | added |
| `brand_antenna_ways_title` | Deux façons de rejoindre Reticulum | Two ways to join Reticulum | First time | mockup |
| `brand_antenna_way_neighbor` | Croiser quelqu’un qui a une antenne | Meet someone who has an antenna | First time, way 1 | mockup |
| `brand_antenna_way_neighbor_body` | Tes messages passent par son antenne, sur le réseau Reticulum. Plus tu es près, mieux ça passe. Tes messages privés restent chiffrés et cette personne ne peut pas les lire. | Your messages go through their antenna, on the Reticulum network. The closer you are, the better it works. Your private messages stay encrypted: that person cannot read them. | First time, way 1 | mockup |
| `brand_antenna_way_own` | Avoir la tienne | Get your own | First time, way 2 | mockup |
| `brand_antenna_way_own_body` | Un petit boîtier radio LoRa, relié en Bluetooth, qui rejoint le réseau Reticulum. Il porte tes messages à plusieurs kilomètres, sans Internet. | A small LoRa radio box, linked over Bluetooth, that joins the Reticulum network. It carries your messages several kilometers, without the Internet. | First time, way 2 | mockup |
| `brand_antenna_map` | Carte des antennes Reticulum | Map of Reticulum antennas | First time, link to rmap.world | mockup |
| `brand_antenna_map_body` | Tenue par la communauté. Celles réglées sur 869,525 MHz, comme Meshmo, relaient tes messages. | Kept by the community. Those set to 869.525 MHz, like Meshmo, relay your messages. | First time, link to rmap.world | mockup |
| `brand_antenna_find` | Chercher mon antenne | Find my antenna | First time, button | mockup |
| `brand_antenna_which` | Quelle antenne choisir ? | Which antenna should I get? | First time, link to the guide | mockup |
| `brand_antenna_link_title` | Relier une antenne | Link an antenna | Link page, title | mockup |
| `brand_antenna_link_intro` | Allume ton antenne et garde-la près du téléphone. | Turn on your antenna and keep it close to your phone. | Link page | mockup |
| `brand_antenna_found` | Antennes trouvées | Antennas found | Link page, section | mockup |
| `brand_antenna_near` | Tout près | Very close | Link page, strong signal | mockup |
| `brand_antenna_far` | Plus loin | Farther away | Link page, weak signal | mockup |
| `brand_antenna_link` | Relier | Link | Link page, button | mockup |
| `brand_antenna_searching` | Recherche en cours… | Searching… | Link page, while scanning | mockup |
| `brand_antenna_linking` | Liaison en cours… | Linking… | Link page, while pairing | added |
| `brand_antenna_link_failed` | La liaison n’a pas abouti. Vérifie le code affiché par l’antenne, puis réessaie. | Linking did not work. Check the code shown by the antenna, then try again. | Link page, pairing failed | added |
| `brand_antenna_next` | Ensuite | Next | Link page, section | mockup |
| `brand_antenna_code_title` | Un code à 6 chiffres | A 6-digit code | Link page | mockup |
| `brand_antenna_code_body` | Ton antenne affiche un code sur son écran. Tape-le quand ton téléphone le demande. C’est à faire une seule fois. | Your antenna shows a code on its screen. Type it when your phone asks for it. You only do this once. | Link page | mockup |
| `brand_antenna_missing` | Ton antenne n’apparaît pas ? Elle doit d’abord être préparée, une fois, depuis un ordinateur. | Can’t see your antenna? It first has to be set up, once, from a computer. | Link page | mockup |
| `brand_antenna_guide` | Voir le guide | See the guide | Link page, link to the guide | mockup |
| `brand_antenna_mine` | Mon antenne | My antenna | Linked, section | mockup |
| `brand_antenna_state_linked` | Reliée | Linked | Linked, state | mockup |
| `brand_antenna_state_searching` | Recherche… | Searching… | Linked, state | mockup |
| `brand_antenna_state_out` | Hors de portée | Out of range | Linked, state | mockup |
| `brand_antenna_battery` | Batterie %1$d %% | Battery %1$d%% | Linked, when the antenna reports it | mockup |
| `brand_antenna_radio` | Réglages radio | Radio settings | Linked | mockup |
| `brand_antenna_radio_body` | Europe, 869,5 MHz. Meshmo les règle pour toi, dans les limites autorisées. | Europe, 869.5 MHz. Meshmo sets them for you, within the legal limits. | Linked | mockup |
| `brand_antenna_airtime` | Temps d’émission | Transmit time | Linked, gauge | mockup |
| `brand_antenna_airtime_value` | %1$d %% sur %2$d %% autorisés | %1$d%% of the %2$d%% allowed | Linked, gauge (used, limit) | mockup |
| `brand_antenna_address` | Mon adresse longue portée | My long-range address | Linked, section; label of my QR code | mockup |
| `brand_antenna_address_ready` | Prête | Ready | Linked, address card | mockup |
| `brand_antenna_address_ready_body` | Les personnes Meshmo que tu croises en Bluetooth la reçoivent toutes seules. Pour les autres, échangez vos codes. | Meshmo users you meet over Bluetooth get it on their own. With anyone else, swap your codes. | Linked, address card | mockup |
| `brand_antenna_address_preparing` | Préparation de ton adresse… | Preparing your address… | Linked, address card, first time | mockup |
| `brand_antenna_address_preparing_body` | Ça prend quelques minutes, une seule fois. Tu peux continuer à utiliser Meshmo. | This takes a few minutes, only once. You can keep using Meshmo. | Linked, address card, first time | mockup |
| `brand_antenna_show_code` | Montrer mon code | Show my code | Linked, button; title of the code page | mockup |
| `brand_antenna_scan_code` | Scanner un code | Scan a code | Linked, button; title of the scan page | mockup |
| `brand_antenna_show_code_body` | Fais scanner ce code à la personne qui veut t’écrire par antenne. | Have the person who wants to write to you by antenna scan this code. | Code page | added |
| `brand_antenna_scan_code_body` | Scanne le code affiché sur l’autre téléphone, dans Antenne puis « Montrer mon code ». | Scan the code shown on the other phone, under Antenna then “Show my code”. | Scan page | added |
| `brand_antenna_scan_invalid` | Ce code n’est pas une adresse Meshmo. | This code is not a Meshmo address. | Scan page, wrong code | added |
| `brand_antenna_camera` | Meshmo a besoin de l’appareil photo pour scanner un code. | Meshmo needs the camera to scan a code. | Scan page, camera permission | added |
| `brand_antenna_restart` | Ferme Meshmo puis rouvre-le pour utiliser cette antenne. | Close Meshmo and open it again to use this antenna. | Linked, when the radio cannot start in this session | added |
| `brand_antenna_forget` | Oublier cette antenne | Forget this antenna | Linked, button | mockup |
| `brand_antenna_forget_note` | Tes conversations restent. Les messages repassent par le Bluetooth seul. | Your conversations stay. Messages go back to Bluetooth alone. | Linked, under the button; confirmation text | mockup |
| `brand_antenna_forget_title` | Oublier cette antenne ? | Forget this antenna? | Confirmation, title | added |
| `brand_antenna_forget_confirm` | Oublier | Forget | Confirmation, button | added |
| `brand_antenna_share_section` | Partage | Sharing | Antenna linked, section | mockup |
| `brand_antenna_share` | Partager mon antenne | Share my antenna | Antenna linked, switch (on by default) | mockup |
| `brand_antenna_share_hint` | Les Meshmo autour de toi sans antenne passent par la tienne pour rejoindre Reticulum. Leurs messages privés restent chiffrés. Ça compte dans ton temps d’émission. | Meshmo users around you without an antenna go through yours to reach Reticulum. Their private messages stay encrypted. It counts in your airtime. | Antenna linked, switch | mockup |
| `brand_far_room_no_antenna` | Pas d’antenne à proximité | No antenna nearby | Home, row "Plus loin", greyed | mockup |
| `brand_far_room_nearby` | Antenne %1$s | Antenna %1$s | Home row and room header, a nearby antenna in use | added |
| `brand_far_room_distance_direct` | tout près | close by | Inside `brand_far_room_nearby` and `brand_antenna_nearby_body` | added |
| `brand_far_room_distance_away` | à %1$d téléphones de toi | %1$d phones away | Same, through other phones | mockup |
| `brand_route_bluetooth` | Remis · Bluetooth | Delivered · Bluetooth | Conversation, under my message | mockup |
| `brand_route_antenna` | Remis · antenne | Delivered · antenna | Conversation, under my message | mockup |
| `brand_route_antenna_pending` | En route par antenne… | On its way by antenna… | Conversation, under my message | mockup |
| `brand_dm_status_antenna` | Chiffré de bout en bout · par antenne | End-to-end encrypted · by antenna | Conversation, header subtitle | mockup |

## Public room

Room "Plus loin" (`docs/PUBLIC-ROOM-ANTENNA.md`). The mockup only draws its row on home: every
other line is marked "added".

| Key | French | English | Where | Source |
|---|---|---|---|---|
| `brand_far_room_title` | Plus loin | Farther away | Home, row in "Salons"; room header title | mockup |
| `brand_far_room_subtitle` | Salon public · par antenne | Public room · by antenna | Room header, under the title | added |
| `brand_far_room_reminder` | Visible par toutes les antennes Meshmo à portée. | Visible to every Meshmo antenna in range. | Room, line above the composer | added |
| `brand_far_room_too_long` | Message trop long pour l’antenne. Raccourcis-le. | Message too long for the antenna. Shorten it. | Room, above the composer, over 240 UTF-8 bytes | added |
| `brand_far_room_offline` | Antenne hors de portée | Antenna out of range | Room, above the composer, antenna not online | added |
| `brand_far_room_wait` | Attends 30 secondes entre 2 messages. | Wait 30 seconds between 2 messages. | Room, above the composer, send refused by the 30 s spacing | added |
| `brand_far_room_no_commands` | Les commandes ne marchent pas dans ce salon. | Commands do not work in this room. | Room, above the composer, text starting with "/" | added |
| `brand_far_room_failed` | Le message n’est pas parti. Réessaie. | The message was not sent. Try again. | Room, above the composer, the antenna refused the message | added |
| `brand_far_room_copy` | Copier le message | Copy message | Sheet of a message | added |
| `brand_far_room_write_private` | Écrire en privé | Write privately | Sheet of a received message | added |
| `brand_far_room_write_private_hint` | Par antenne, chiffré de bout en bout | By antenna, end-to-end encrypted | Sheet of a received message, under "Écrire en privé" | added |
| `brand_far_room_block` | Bloquer | Block | Sheet of a received message | added |
| `brand_far_room_block_hint` | Tu ne verras plus ses messages, ni dans ce salon ni en privé par antenne. | You will no longer see their messages, in this room or privately by antenna. | Sheet of a received message, under "Bloquer" | added |

The row and the room also reuse `brand_antenna_title` (Antenne, right label of the row),
`brand_rooms_no_message` (Pas encore de message), `brand_antenna_address_preparing`
(Préparation de ton adresse…, above the composer while the address is not ready) and
`brand_header_back_home`.

## Reused existing strings

| Key | French | Where |
|---|---|---|
| `brand_diagnostic_denied`, `brand_diagnostic_denied_help` | Autorisation manquante | Link page without the Bluetooth permission; state of the linked antenna |
| `brand_diagnostic_off`, `brand_diagnostic_off_help` | Bluetooth désactivé | Link page with Bluetooth off; state of the linked antenna |
| `brand_diagnostic_location_off`, `brand_diagnostic_location_off_help` | Services de localisation désactivés | Link page with location services off (Android then finds no antenna) |
| `brand_diagnostic_unavailable`, `brand_diagnostic_unavailable_help` | Bluetooth indisponible | Link page on a phone without Bluetooth |
| `brand_bluetooth_action` | Activer | Button that asks for the permission, Bluetooth or the camera |
| `brand_diagnostic_settings` | Ouvrir les réglages | Link page, next to "Activer" |
| `brand_settings_back`, `brand_settings_close` | Retour, Fermer | Screen reader labels of the header buttons |

The guide link ("Quelle antenne choisir ?", "Voir le guide") opens `https://meshmo.app/antennes/`.

## Security fixes (2026-12-10)

Texts added by `docs/SECURITY-FIXES-2026-12-10.md`. `brand_far_room_wait` above now says 30 seconds.

| Key | French | English | Where | Source |
|---|---|---|---|---|
| `brand_far_room_wait_countdown` | Prochain message possible dans %1$d s. | Next message possible in %1$d s. | Room, above the composer, while sending is off during the 30 s wait (counts down) | added |
| `brand_lxmf_address_linked` | Cette adresse est liée à %1$s. | This address is linked to %1$s. | Antenna, "Scanner un code", and sheet of a room message after "Écrire en privé", when a Bluetooth contact already has the address | added |

## Blocked people (2026-12-13)

Settings page listing every block (Bluetooth, location rooms, antenna) with an unblock button, and
a long-press sheet in antenna-only conversations. Android keys first, then iOS keys
(`overlay/ios/*.lproj/Brand.strings`, where `%1$s` is written `%1$@`).

| Android key | iOS key | French | English |
|---|---|---|---|
| `brand_blocked_title` | `brand.blocked.title` | Personnes bloquées | Blocked people |
| `brand_blocked_hint` | `brand.blocked.settings_hint` | Tu ne vois plus leurs messages. | You no longer see their messages. |
| `brand_blocked_intro` | `brand.blocked.intro` | Tu ne vois plus leurs messages, et elles ne peuvent plus t’écrire en privé. | You no longer see their messages, and they can no longer write to you privately. |
| `brand_blocked_section_nearby` | `brand.blocked.section_nearby` | Bluetooth et salons | Bluetooth and rooms |
| `brand_blocked_section_antenna` | `brand.blocked.section_antenna` | Par antenne | By antenna |
| `brand_blocked_room` | `brand.blocked.detail_room` | Plus loin · salon public | Farther away · public room |
| `brand_blocked_antenna` | `brand.blocked.detail_conversation` | Conversation par antenne | Antenna conversation |
| `brand_blocked_no_name` | `brand.blocked.no_name` | Sans nom | No name |
| `brand_blocked_no_name_address` | | Sans nom · %1$s | No name · %1$s |
| `brand_blocked_unblock` | `brand.blocked.unblock` | Débloquer | Unblock |
| `brand_blocked_unblock_cd` | `brand.blocked.unblock_named` | Débloquer %1$s | Unblock %1$s |
| `brand_blocked_unblocked` | `brand.blocked.unblocked` | %1$s est débloqué | %1$s is unblocked |
| upstream `undo` | `brand.blocked.undo` | Annuler | Undo |
| `brand_blocked_failed` | | Ça n’a pas marché. Réessaie. | That did not work. Try again. |
| `brand_blocked_empty` | `brand.blocked.empty` | Personne n’est bloqué. | Nobody is blocked. |
| `brand_antenna_chat_block` | `brand.blocked.block_named` | Bloquer %1$s | Block %1$s |
| `brand_antenna_chat_block_hint` | `brand.blocked.block_hint` | Tu ne verras plus ses messages, ni par antenne ni dans le salon Plus loin. | You will no longer see their messages, by antenna or in the Farther away room. |
| `brand_antenna_chat_blocked` | `brand.blocked.status` | Bloqué | Blocked |
| `brand_antenna_chat_blocked_bar` | `brand.blocked.composer` | Tu as bloqué %1$s. Tu ne reçois plus ses messages. | You blocked %1$s. You no longer receive their messages. |
| | `brand.blocked.message_actions` | Actions sur le message | Message actions |

The sheet's copy action reuses `brand_far_room_copy` / `brand.far_room.copy`.
