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
| `brand_antenna_none_title` | Pas d’antenne à proximité | No antenna nearby | First time, status | mockup 2026-12 |
| `brand_antenna_none_body` | Dès qu’un Meshmo autour de toi en a une, « Plus loin » s’ouvre tout seul. | As soon as a Meshmo user around you has one, “Farther away” opens by itself. | First time, status | mockup 2026-12 |
| `brand_antenna_nearby_title` | Antenne à proximité | Antenna nearby | First time, status, a nearby antenna in use | mockup 2026-12 |
| `brand_antenna_nearby_body` | Tes messages « Plus loin » passent par l’antenne d’un Meshmo, %1$s. Tes messages privés restent chiffrés et cette personne ne peut pas les lire. | Your “Farther away” messages go through a Meshmo user’s antenna, %1$s. Your private messages stay encrypted: that person cannot read them. | First time, status | mockup 2026-12 |
| `brand_antenna_own_title` | Ta propre antenne | Your own antenna | First time, card title | mockup 2026-12 |
| `brand_antenna_own_body` | Un petit boîtier radio relié à ton téléphone. Tes messages peuvent faire plusieurs kilomètres, sans Internet. | A small radio box linked to your phone. Your messages can travel several kilometers, without the Internet. | First time, card | mockup 2026-12 |
| `brand_antenna_order` | Commander une antenne | Order an antenna | First time, main button, opens the site | mockup 2026-12 |
| `brand_antenna_have_one` | J’en ai une, la relier | I have one, link it | First time, second button, opens the link page | mockup 2026-12 |
| `brand_antenna_map` | Carte des antennes | Antenna map | First time, map card, opens rmap.world | mockup 2026-12 |
| `brand_antenna_map_body` | Tenue par la communauté. Seules celles qui ont tous les réglages radio de Meshmo peuvent relayer tes messages. | Kept by the community. Only those with all of Meshmo’s radio settings can relay your messages. | First time, link to rmap.world | mockup |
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
| `brand_antenna_missing` | Ton antenne n’apparaît pas ? Elle doit d’abord être préparée, une fois, depuis un ordinateur. | Can’t see your antenna? It first has to be set up, once, from a computer. | Link page | mockup |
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
| `brand_antenna_scan_code_body` | Scanne le code affiché sur l’autre téléphone, dans Antenne puis « Montrer mon code ». | Scan the code shown on the other phone, under Antenna then “Show my code”. | Scan page | added |
| `brand_antenna_scan_invalid` | Ce code n’est pas une adresse Meshmo. | This code is not a Meshmo address. | Scan page, wrong code | added |
| `brand_antenna_camera` | Meshmo a besoin de l’appareil photo pour scanner un code. | Meshmo needs the camera to scan a code. | Scan page, camera permission | added |
| `brand_antenna_restart` | Ferme Meshmo puis rouvre-le pour utiliser cette antenne. | Close Meshmo and open it again to use this antenna. | Linked, when the radio cannot start in this session | added |
| `brand_antenna_forget` | Oublier cette antenne | Forget this antenna | Linked, button | mockup |
| `brand_antenna_forget_note` | Tes conversations restent. Les messages repassent par le Bluetooth seul. | Your conversations stay. Messages go back to Bluetooth alone. | Linked, under the button; confirmation text | mockup |
| `brand_antenna_forget_title` | Oublier cette antenne ? | Forget this antenna? | Confirmation, title | added |
| `brand_antenna_forget_confirm` | Oublier | Forget | Confirmation, button | added |
| `brand_antenna_share_section` | Partage | Sharing | Antenna linked, section | mockup |
| `brand_antenna_share` | Partager mon antenne | Share my antenna | Antenna linked, switch (on by default) | mockup |
| `brand_antenna_share_hint` | Les Meshmo autour de toi sans antenne passent par la tienne pour rejoindre Reticulum. Leurs messages privés restent chiffrés. Ça compte dans ton temps d’émission. | Meshmo users around you without an antenna go through yours to reach Reticulum. Their private messages stay encrypted. It counts in your airtime. | Antenna linked, switch | mockup |
| `brand_far_room_no_antenna` | Pas d’antenne à proximité | No antenna nearby | Home, row "Plus loin", greyed | mockup |
| `brand_far_room_nearby` | Antenne %1$s | Antenna %1$s | Home row and room header, a nearby antenna in use | added |
| `brand_far_room_distance_direct` | tout près | close by | Inside `brand_far_room_nearby` and `brand_antenna_nearby_body` | added |
| `brand_far_room_distance_away` | à %1$d téléphones de toi | %1$d phones away | Same, through other phones | mockup |
| `brand_route_bluetooth` | par Bluetooth | by Bluetooth | Conversation, read aloud for the icon beside the time of my message | added |
| `brand_route_antenna` | par antenne | by antenna | Conversation, read aloud for the icon beside the time of my message | added |
| `brand_route_antenna_pending` | en route par antenne | on its way by antenna | Conversation, read aloud for the icon beside the time of my message | added |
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

"Voir le guide" opens `https://meshmo.app/antennes/` (`/en/antennas/` in English). "Commander une
antenne" opens the hardware part of the same page, `#materiel`, until the site has a shop page.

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

## Message requests (2026-12-25)

Private messages by antenna from people who are not contacts: 1 row on the home screen, a list, then
each request with accept, delete and block. In iOS, `%1$s` is written `%1$@`.

| Android key | iOS key | French | English |
|---|---|---|---|
| `brand_requests_title` | `brand.requests.title` | Demandes | Requests |
| `brand_requests_subtitle` | `brand.requests.subtitle` | Des personnes que tu n’as pas en contact | People who are not in your contacts |
| `brand_requests_and_others` (one) | `brand.requests.and_one` | %1$s et 1 autre personne | %1$s and 1 other person |
| `brand_requests_and_others` (other) | `brand.requests.and_other` | %1$s et %2$d autres personnes | %1$s and %2$d other people |
| `brand_requests_unknown` (other) | `brand.requests.unknown_other` | %1$d personnes inconnues | %1$d unknown people |
| `brand_requests_note` | `brand.requests.note` | Ces personnes voient que leur message est arrivé, pas si tu l’as lu. | They see that their message arrived, not whether you read it. |
| `brand_request_unknown` | `brand.request.unknown` | Personne inconnue | Unknown person |
| `brand_request_spoke` | `brand.request.spoke` | A parlé dans « Plus loin » | Spoke in “Farther away” |
| `brand_request_address` | `brand.request.address` | Adresse %1$s | Address %1$s |
| `brand_request_new` | `brand.request.new` | Nouvelle demande | New request |
| `brand_request_wants` | `brand.request.wants` | %1$s veut t’écrire | %1$s wants to write to you |
| `brand_request_wants_unknown` | `brand.request.wants_unknown` | Une personne inconnue veut t’écrire | An unknown person wants to write to you |
| `brand_request_about` | `brand.request.about` | Cette personne a parlé dans « Plus loin » sous ce pseudo. Tu ne l’as pas en contact. | This person spoke in “Farther away” under this nickname. They are not in your contacts. |
| `brand_request_about_unknown` | `brand.request.about_unknown` | Tu n’as pas cette personne en contact, et Meshmo ne connaît pas son pseudo. | This person is not in your contacts, and Meshmo does not know their nickname. |
| `brand_request_accept` | `brand.request.accept` | Accepter | Accept |
| `brand_request_block` | `brand.request.block` | Bloquer | Block |
| `brand_request_accepted` | `brand.request.accepted` | Demande acceptée | Request accepted |
| `brand_blocked_failed` | `brand.request.failed` | Ça n’a pas marché. Réessaie. | That did not work. Try again. |
| `brand_request_notification_text` | `brand.request.notification` | Une personne que tu n’as pas en contact t’a écrit par antenne. | Someone who is not in your contacts wrote to you by antenna. |
| `brand_request_channel` | | Demandes par antenne | Antenna requests |
| | `brand.alias.title` | Alias local | Local alias |
| | `brand.alias.placeholder` | Nom pour cette personne | Name for this person |
| | `brand.alias.hint` | Seulement sur ce téléphone. Laisse vide pour garder son pseudo. | Only on this phone. Leave blank to keep their own nickname. |

The notification title is `brand_request_notification_title` on Android and `brand.request.new` on iOS.
Deleting reuses the text of the conversations (`brand.swipe.delete` on iOS). The `brand.alias.*` keys
name an antenna-only conversation on iOS; Android uses bitchat's own alias field.
