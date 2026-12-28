# Messages for absent people

When a private message sent by antenna gets no answer, the phone leaves it in a mailbox on the
radio network. The recipient fetches it once back in range. The mailbox is a standard LXMF
propagation node: any one works, whoever runs it, and nothing in it is specific to Meshmo.

Code: `overlay/ios-python/brand_mailbox.py` (copied as `overlay/android/python/meshmo_mailbox.py`),
`MeshmoResendRules` in `overlay/android/java/brand/MeshmoLxmfChat.kt`, `BrandLXMFTransport.swift`.
Tests: `tests/test_brand_mailbox.py`, `tests/antennas_in_a_row.py absent`, `MeshmoLxmfChatTest`,
`BrandMeshTests`. Simulated only: no mailbox was tried over real antennas.

## The mailbox

- A computer that stays on, with its own antenna on the same radio settings as the app
  (869.525 MHz, 250 kHz, SF 11, CR 4/5), running `lxmd` with `enable_node = yes`.
- It announces itself. With the default settings of `lxmd` it does so every 6 hours, and keeps a
  message for 30 days at most.
- Phones only deposit and fetch. A phone never keeps messages for others.
- Without a mailbox within reach, messages work as before.

## Which mailbox

- The nearest one heard, in number of antennas crossed. It is remembered from one start to the
  next, in the storage that a wipe deletes.
- A deposit costs a proof of work, whose price the mailbox sets. Above 24, minutes of computing
  on a phone, the mailbox is ignored.
- After 4 failed visits in a row it is forgotten, and the next one heard is chosen.

## Sending

1. The message goes straight to the recipient, as before.
2. When LXMF gives up, the message is encrypted for the recipient and left with the mailbox.
   Each message is deposited once.
3. It is sent again, straight to the recipient, when that person is heard. The message ID stays
   the same, so the recipient keeps one copy.

LXMF tells the sender that the mailbox has the message, not that the recipient fetched it. Until
a direct send is confirmed, the message is therefore not shown as delivered, even if the person
has read it. On iPhone, bitchat's router may show it as failed after 24 hours or 8 tries.

On iPhone, bitchat's router repeats messages by antenna. On Android it only does so over
Bluetooth and the Internet, so Meshmo does it for the antenna: text messages less than 24 hours
old, 10 at a time, at least 1 minute between 2 tries when the person is heard, 5 minutes when our
own antenna comes back. Blocked contacts are skipped.

## Fetching

20 seconds after a mailbox is chosen, then every 30 minutes. A failed visit is tried again after
5 minutes. The link is closed after each visit, to leave the channel free.

## What the mailbox sees

- For each message: the recipient's address, the size and the time. The text and the sender are
  encrypted for the recipient.
- For each visit: the address of the phone that fetches, which has to identify itself.
