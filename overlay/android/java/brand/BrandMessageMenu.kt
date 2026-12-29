package com.bitchat.android.brand

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.BitchatBottomSheet
import com.bitchat.android.geohash.ChannelID
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import com.bitchat.android.nostr.GeohashAliasRegistry
import com.bitchat.android.services.ContactDirectory
import com.bitchat.android.services.ContactIdentityResolver
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.isFromSelf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PHAROS = "https://www.internet-signalement.gouv.fr"
private const val SYSTEM_SENDER = "system"

/** "Write privately" in the menu of a message. */
private class WritePrivately(
    val icon: ImageVector,
    val hint: String? = null,
    /** Opens the conversation, or returns why it did not. */
    val open: suspend () -> String?,
)

/** "Block" in the menu of a message, also offered with a report. [run] is false when nothing was blocked. */
private class BlockAuthor(val title: String, val hint: String, val run: suspend () -> Boolean)

private enum class Stage { MENU, REASON, PREVIEW }

/** True for a message this phone received from a person. */
private fun ChatViewModel.received(message: BitchatMessage): Boolean =
    message.sender != SYSTEM_SENDER && !message.isFromSelf(nickname.value, myPeerID)

/** True for a message written on this phone. */
private fun ChatViewModel.sentByMe(message: BitchatMessage): Boolean =
    message.sender != SYSTEM_SENDER && message.isFromSelf(nickname.value, myPeerID)

/**
 * Menu of a long-pressed message in a public room: around me, an area or the antenna room.
 * False, and nothing shown, without a message.
 */
@Composable
fun brandRoomMessageSheet(message: BitchatMessage?, viewModel: ChatViewModel, onDismiss: () -> Unit): Boolean {
    if (message == null) return false
    if (remember(message) { viewModel.sentByMe(message) }) {
        OwnMessageSheet(message, BrandOutgoing(viewModel, null, message.channel, ""), onDismiss)
        return true
    }
    val context = LocalContext.current
    val area = remember(message) { (viewModel.selectedLocationChannel.value as? ChannelID.Location)?.channel?.geohash }
    val farRoom = MeshmoRoomRules.isRoom(message.channel)
    val received = remember(message) {
        val senderID = message.senderPeerID
        // Around me the sender's ID decides: someone else using this phone's name can be reported.
        if (area == null && !farRoom && senderID != null && message.sender != SYSTEM_SENDER) senderID != viewModel.myPeerID
        else viewModel.received(message)
    }
    // The author of an antenna message whose key is no longer known can only be reported.
    val canAct = received && (!farRoom || remember(message) { MeshmoRoomChat.hasAuthor(message) })
    val hint = stringResource(R.string.brand_message_block_hint)
    val blockTitle = stringResource(R.string.brand_far_room_block)

    val write = when {
        !canAct -> null
        farRoom -> WritePrivately(brandAntennaIcon(), stringResource(R.string.brand_far_room_write_private_hint)) {
            when (val scan = MeshmoRoomChat.privateConversation(context, message)) {
                is MeshmoLxmf.Scan.Open -> { viewModel.showPrivateChatSheet(scan.conversation); null }
                // Never opened in silence: the sheet says who has this address.
                is MeshmoLxmf.Scan.LinkedTo ->
                    context.getString(R.string.brand_lxmf_address_linked, MeshmoLxmf.conversationName(scan.contact))
                MeshmoLxmf.Scan.Refused -> null
            }
        }
        else -> WritePrivately(Icons.Outlined.ChatBubbleOutline) {
            val peerID = message.senderPeerID
            when {
                area == null -> (peerID ?: viewModel.getPeerIDForNickname(message.sender))?.let(viewModel::showPrivateChatSheet)
                peerID?.startsWith("nostr:") == true -> viewModel.startGeohashDMByShortId(peerID.removePrefix("nostr:"))
                else -> viewModel.startGeohashDMByNickname(message.sender)
            }
            null
        }
    }
    val block = when {
        !canAct -> null
        farRoom -> BlockAuthor(blockTitle, stringResource(R.string.brand_far_room_block_hint)) { MeshmoRoomChat.block(context, message) }
        area != null -> BlockAuthor(blockTitle, hint) { blockArea(viewModel, message, message.senderNostrPubkey) }
        else -> BlockAuthor(blockTitle, hint) { blockNearby(viewModel, message.senderPeerID) }
    }
    val place = when {
        farRoom -> stringResource(R.string.brand_far_room_title)
        area != null -> "#$area"
        else -> message.channel?.takeIf { it.startsWith("#") } ?: stringResource(R.string.brand_room_title)
    }
    MessageSheet(message, message.sender, place, canReport = received, write, block, onDismiss)
    return true
}

/**
 * Menu of a long-pressed message in a private conversation or a private group. [antenna] and
 * [group] are null for a conversation of another kind, [outgoing] when the person is blocked.
 */
@Composable
fun BrandPrivateMessageSheet(
    message: BitchatMessage?,
    viewModel: ChatViewModel,
    peerID: String,
    title: String,
    antenna: BrandAntennaChat?,
    group: MeshmoGroup?,
    blocked: Boolean,
    outgoing: BrandOutgoing?,
    onDismiss: () -> Unit,
) {
    if (message == null) return
    if (remember(message) { viewModel.sentByMe(message) }) {
        OwnMessageSheet(message, outgoing, onDismiss)
        return
    }
    if (!remember(message) { viewModel.received(message) }) return
    val context = LocalContext.current
    val area = peerID.startsWith("nostr_") || peerID.startsWith("nostr:")
    val name = when {
        antenna != null -> brandAntennaName(title, antenna)
        group != null || area -> message.sender
        else -> title
    }
    val hint = stringResource(R.string.brand_message_block_hint)
    val blockTitle = stringResource(R.string.brand_antenna_chat_block, name)
    val block = when {
        blocked || antenna?.blocked == true -> null
        antenna != null -> BlockAuthor(blockTitle, stringResource(R.string.brand_antenna_chat_block_hint)) {
            brandBlockAntenna(context, viewModel, antenna, title)
        }
        else -> BlockAuthor(blockTitle, hint) {
            val done = when {
                area -> blockArea(viewModel, message, GeohashAliasRegistry.get(peerID) ?: message.senderNostrPubkey)
                else -> blockNearby(viewModel, message.senderPeerID ?: peerID, group)
            }
            // The line bitchat writes about a block goes to the public room, out of sight from here.
            if (done) toast(context, context.getString(R.string.brand_block_done, name))
            done
        }
    }
    val place = stringResource(if (group != null) R.string.brand_report_place_group else R.string.brand_report_place_private)
    MessageSheet(message, name, place, canReport = true, write = null, block, onDismiss)
}

/** Menu of a message of mine: send it again when it did not leave, copy its words. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OwnMessageSheet(message: BitchatMessage, outgoing: BrandOutgoing?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val resend = outgoing != null && remember(message, outgoing) { outgoing.canResend(message) && BrandSends.hasFile(message) } &&
        !BrandSends.isResending(message.id)
    val copy = message.type == BitchatMessageType.Message
    if (!resend && !copy) return
    BitchatBottomSheet(onDismissRequest = onDismiss) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(brandShades.page)
                .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 24.dp),
        ) {
            Column(Modifier.padding(horizontal = 4.dp)) {
                OwnMessageNote(stringResource(R.string.brand_message_mine, shortTime(message.timestamp.time)), maxLines = 1)
                OwnMessageNote(remember(message) { brandMessageWords(message) { context.getString(it) } }, maxLines = 3)
            }
            if (resend) {
                OwnMessageAction(Icons.Filled.Refresh, stringResource(R.string.brand_resend)) {
                    outgoing?.resend(message)
                    onDismiss()
                }
            }
            if (copy) {
                OwnMessageAction(Icons.Outlined.ContentCopy, stringResource(R.string.brand_far_room_copy)) {
                    clipboard.setText(AnnotatedString(message.content))
                    onDismiss()
                }
            }
        }
    }
}

@Composable
private fun OwnMessageNote(text: String, maxLines: Int) {
    Text(text, fontSize = 14.sp, lineHeight = 20.sp, color = SettingsMuted, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun OwnMessageAction(icon: ImageVector, title: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(brandShades.card)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = brandShades.accent, modifier = Modifier.size(24.dp))
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = brandShades.text)
    }
}

/** Blocks the exact key: names are not unique in an area. */
private fun blockArea(viewModel: ChatViewModel, message: BitchatMessage, publicKey: String?): Boolean {
    if (publicKey.isNullOrBlank()) return false
    viewModel.blockUserInGeohash(message.sender, publicKey)
    return true
}

/** Blocks the person behind [peerID], also when they left: bitchat's own call needs them around. */
private fun blockNearby(viewModel: ChatViewModel, peerID: String?, group: MeshmoGroup? = null): Boolean {
    if (peerID == null) return false
    if (viewModel.privateChatManager.blockPeer(peerID, viewModel.meshServiceFacade)) {
        BrandPersonBlock.changed()
        return true
    }
    val fingerprint = group?.members?.firstOrNull { it.fingerprint.startsWith(peerID) }?.fingerprint
        ?: ContactIdentityResolver.fingerprintFromContactConversationId(ContactDirectory.canonicalConversationId(peerID))
        ?: ContactDirectory.resolve(peerID).noisePublicKey?.let { ContactIdentityResolver.fingerprintHex(it) }
        ?: return false
    viewModel.brandBlockLists.addBlockedUser(fingerprint)
    BrandPersonBlock.changed()
    return true
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

/** One sheet for the whole path: the menu, the reason of a report, then what will be sent. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageSheet(
    message: BitchatMessage,
    name: String,
    place: String,
    canReport: Boolean,
    write: WritePrivately?,
    block: BlockAuthor?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val words = remember(message) { brandMessageWords(message) { context.getString(it) } }
    var stage by remember(message) { mutableStateOf(Stage.MENU) }
    var busy by remember(message) { mutableStateOf(false) }
    var reason by remember(message) { mutableStateOf<BrandReportReason?>(null) }
    var detail by remember(message) { mutableStateOf("") }
    var alsoBlock by remember(message) { mutableStateOf(block != null) }
    var blockAsked by remember(message) { mutableStateOf(false) }
    /** Why "Write privately" did not open, or where to send a copied report. */
    var notice by remember(message) { mutableStateOf<String?>(null) }

    suspend fun runBlock(author: BlockAuthor) {
        if (!author.run()) toast(context, context.getString(R.string.brand_message_block_failed, name))
    }

    /** The block chosen with the report: once, when the report leaves the app. */
    suspend fun blockWithReport() {
        if (block == null || !alsoBlock || blockAsked) return
        blockAsked = true
        runBlock(block)
    }

    BitchatBottomSheet(onDismissRequest = onDismiss) {
        BackHandler(enabled = stage != Stage.MENU) {
            notice = null
            stage = if (stage == Stage.PREVIEW) Stage.REASON else Stage.MENU
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(brandShades.page)
                .imePadding()
                .padding(top = 20.dp, bottom = 20.dp),
        ) {
            when (stage) {
                Stage.MENU -> {
                    SheetTitle(name)
                    SheetNote(words, maxLines = 2)
                    if (message.type == BitchatMessageType.Message) {
                        FarRoomAction(
                            icon = Icons.Outlined.ContentCopy,
                            title = stringResource(R.string.brand_far_room_copy),
                            enabled = !busy,
                            onClick = {
                                clipboard.setText(AnnotatedString(message.content))
                                onDismiss()
                            },
                        )
                    }
                    if (write != null) {
                        FarRoomAction(
                            icon = write.icon,
                            title = stringResource(R.string.brand_far_room_write_private),
                            hint = write.hint,
                            enabled = !busy,
                            onClick = {
                                busy = true
                                scope.launch {
                                    notice = write.open()
                                    busy = false
                                    if (notice == null) onDismiss()
                                }
                            },
                        )
                        notice?.let { SheetNotice(it) }
                    }
                    if (canReport) {
                        FarRoomAction(
                            icon = Icons.Outlined.Flag,
                            title = stringResource(R.string.brand_report_action),
                            hint = stringResource(R.string.brand_report_action_hint),
                            enabled = !busy,
                            onClick = {
                                notice = null
                                stage = Stage.REASON
                            },
                        )
                    }
                    if (block != null) {
                        FarRoomAction(
                            icon = Icons.Outlined.Block,
                            title = block.title,
                            hint = block.hint,
                            enabled = !busy,
                            danger = true,
                            onClick = {
                                busy = true
                                scope.launch {
                                    runBlock(block)
                                    onDismiss()
                                }
                            },
                        )
                    }
                }
                Stage.REASON -> {
                    SheetScroll {
                        SheetTitle(stringResource(R.string.brand_report_title, name))
                        SheetNote(stringResource(R.string.brand_report_quote, words), maxLines = 2)
                        Column(Modifier.selectableGroup()) {
                            BrandReportReason.entries.forEach { choice ->
                                ReasonRow(stringResource(choice.label), selected = reason == choice) { reason = choice }
                            }
                        }
                        OutlinedTextField(
                            value = detail,
                            onValueChange = { detail = BrandReportRules.clip(it, BrandReportRules.MAX_DETAIL) },
                            label = { Text(stringResource(R.string.brand_report_detail)) },
                            maxLines = 4,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                        if (block != null) {
                            Column(Modifier.padding(horizontal = 6.dp)) {
                                SettingsToggle(
                                    title = stringResource(R.string.brand_report_also_block, name),
                                    hint = stringResource(R.string.brand_message_block_hint),
                                    checked = alsoBlock,
                                    onCheckedChange = { alsoBlock = it },
                                )
                            }
                        }
                    }
                    SheetButton(stringResource(R.string.brand_report_continue), enabled = reason != null) { stage = Stage.PREVIEW }
                }
                Stage.PREVIEW -> {
                    val chosen = reason ?: return@Column
                    val rows = remember(chosen, detail) {
                        brandReportRows(message, brandReportDate(context, message), place, chosen, detail) { context.getString(it) }
                    }
                    SheetScroll {
                        SheetTitle(stringResource(R.string.brand_report_preview_title))
                        SheetNote(stringResource(R.string.brand_report_preview_body))
                        Column(
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp)
                                .background(brandShades.card, RoundedCornerShape(18.dp))
                                .padding(16.dp),
                        ) {
                            rows.forEach { row ->
                                Column(Modifier.semantics(mergeDescendants = true) { }) {
                                    Text(row.label, fontSize = 13.sp, color = SettingsMuted)
                                    Text(row.value, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = brandShades.text)
                                }
                            }
                        }
                        SheetNote(stringResource(R.string.brand_report_privacy))
                        DangerNote()
                    }
                    notice?.let { SheetNotice(it) }
                    val noMailApp = stringResource(R.string.brand_report_no_mail, BrandReportRules.ADDRESS)
                    val copied = stringResource(R.string.brand_report_copied, BrandReportRules.ADDRESS)
                    SheetButton(stringResource(R.string.brand_report_open_mail), enabled = !busy) {
                        if (brandOpenReportMail(context, rows)) {
                            busy = true
                            scope.launch {
                                blockWithReport()
                                onDismiss()
                            }
                        } else {
                            notice = noMailApp
                        }
                    }
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            clipboard.setText(AnnotatedString(BrandReportRules.body(rows)))
                            notice = copied
                            scope.launch { blockWithReport() }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.brand_report_copy), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** Blocks the author of an antenna conversation, there and in the public antenna room. */
private suspend fun brandBlockAntenna(context: Context, viewModel: ChatViewModel, chat: BrandAntennaChat, title: String): Boolean {
    val people = BrandBlockedPeople.of(context, viewModel)
    val blocked = withContext(Dispatchers.IO) {
        runCatching {
            val key = BrandBlockedPeople.publicKeyFor(context, chat.address)
            people.blockAntenna(chat.address, key, BrandBlockedRules.conversationName(title))
        }.getOrDefault(false)
    }
    // Their messages already shown in the public room go too.
    if (blocked) MeshmoRoomChat.removeAuthor(chat.address)
    return blocked
}

/** What scrolls when the text is large or the keyboard is up; the button under it stays in view. */
@Composable
private fun ColumnScope.SheetScroll(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState()),
        content = content,
    )
}

@Composable
private fun SheetTitle(text: String) {
    Text(
        text = text,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.ExtraBold,
        color = brandShades.text,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .semantics { heading() },
    )
}

@Composable
private fun SheetNote(text: String, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text = text,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = SettingsMuted,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp),
    )
}

@Composable
private fun SheetNotice(text: String) {
    Text(
        text = text,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.SemiBold,
        color = SettingsRust,
        modifier = Modifier
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun DangerNote() {
    val lead = stringResource(R.string.brand_report_danger)
    val body = stringResource(R.string.brand_report_danger_body)
    val link = SpanStyle(color = brandShades.text, textDecoration = TextDecoration.Underline)
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = brandShades.text, fontWeight = FontWeight.Bold)) { append(lead) }
        append(" ")
        append(body.substringBefore(PHAROS_NAME))
        withLink(LinkAnnotation.Url(PHAROS, TextLinkStyles(style = link))) { append(PHAROS_NAME) }
        append(body.substringAfter(PHAROS_NAME))
    }
    Text(
        text = text,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = SettingsMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp),
    )
}

private const val PHAROS_NAME = "Pharos"

@Composable
private fun SheetButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(26.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp)
            .heightIn(min = 52.dp),
    ) {
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ReasonRow(text: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .heightIn(min = 48.dp)
            .padding(horizontal = 20.dp, vertical = 4.dp),
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = SettingsForest, unselectedColor = SettingsMuted),
        )
        Text(text, fontSize = 16.sp, color = brandShades.text, modifier = Modifier.weight(1f))
    }
}
