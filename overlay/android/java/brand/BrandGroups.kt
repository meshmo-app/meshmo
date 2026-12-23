package com.bitchat.android.brand

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.BitchatBottomSheet
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.PeerCapabilities
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.ConversationSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Screens of the private groups: the group rows and button of home, "New group", a group's
 * page and the header of its conversation. They mirror the iPhone screens (BrandGroups.swift)
 * and only call MeshmoGroups, which does the work.
 */

/** True inside a group conversation, where each bubble names its sender. */
val LocalBrandGroupChat = compositionLocalOf { false }

/** One row of the conversations on home: a conversation, a group, or a group with its conversation. */
internal class BrandHomeRow(val id: String, val conversation: ConversationSummary?, val group: MeshmoGroup?)

/** Someone in Bluetooth range who could be invited. */
internal class BrandGroupPerson(val peerID: String, val name: String, val supportsGroups: Boolean)

/** A member as the group page lists it. */
internal class BrandGroupMemberRow(val name: String, val isCreator: Boolean)

/** Rules of the group screens. Pure, so they can be unit tested. */
internal object BrandGroupRules {
    const val MAX_NAME_LENGTH = MeshmoGroupCoordinator.MAX_GROUP_NAME_LENGTH
    /** 16 members with the creator. */
    const val MAX_INVITED = MeshmoGroup.MAX_MEMBERS - 1

    /**
     * Conversations in the order home already gives them, a group's conversation shown as that
     * group; the groups nobody wrote in yet come last, in the order they were joined.
     */
    fun rows(conversations: List<ConversationSummary>, groups: List<MeshmoGroup>): List<BrandHomeRow> {
        val byConversation = groups.associateBy { it.conversationID }
        val listed = conversations.map { BrandHomeRow(it.conversationID, it, byConversation[it.conversationID]) }
        val shown = conversations.mapTo(HashSet()) { it.conversationID }
        return listed + groups.filter { it.conversationID !in shown }.map { BrandHomeRow(it.conversationID, null, it) }
    }

    /** [name] cut to the 40 characters a group name may have, as a person counts them. */
    fun clippedName(name: String): String {
        var clipped = name
        while (MeshmoGroupCoordinator.characters(clipped) > MAX_NAME_LENGTH) {
            clipped = clipped.dropLast(if (clipped.length > 1 && clipped.last().isLowSurrogate()) 2 else 1)
        }
        return clipped
    }

    /** Members with the creator first, then in roster order. */
    fun members(group: MeshmoGroup): List<BrandGroupMemberRow> =
        group.members
            .map { BrandGroupMemberRow(it.nickname, it.fingerprint == group.creatorFingerprint) }
            .sortedByDescending { it.isCreator }

    /** A mesh peer id is the first 16 hex digits of its fingerprint. */
    fun isMember(group: MeshmoGroup, peerID: String): Boolean =
        peerID.isNotEmpty() && group.members.any { it.fingerprint.startsWith(peerID) }

    /** The people in range, by name; [capable] says whether a phone announced that it handles groups. */
    fun people(
        connected: List<String>,
        nicknames: Map<String, String>,
        myPeerID: String,
        isBlocked: (String) -> Boolean,
        capable: (String) -> Boolean,
    ): List<BrandGroupPerson> =
        connected
            .filter { it != myPeerID && !isBlocked(it) }
            .distinct()
            .map { BrandGroupPerson(it, nicknames[it]?.takeIf(String::isNotBlank) ?: it, capable(it)) }
            .sortedBy { it.name.lowercase() }

    /** What home shows under a group's name: who said what last, or the notice of a system line. */
    fun preview(last: BitchatMessage?, myNickname: String?, format: (String, String) -> String): String? = when {
        last == null -> null
        last.sender == "system" || last.sender == myNickname -> last.content
        else -> format(last.sender, last.content)
    }
}

/** The string that says what MeshmoGroups answered; some take the person's name. Null for success. */
internal fun brandGroupMessageID(result: MeshmoGroupResult): Int? = when (result) {
    MeshmoGroupResult.OK -> null
    MeshmoGroupResult.EMPTY_NAME, MeshmoGroupResult.NAME_TOO_LONG -> R.string.brand_group_error_name_too_long
    MeshmoGroupResult.IDENTITY_UNAVAILABLE -> R.string.brand_group_error_identity
    MeshmoGroupResult.CREATE_FAILED -> R.string.brand_group_error_create
    MeshmoGroupResult.UNKNOWN_GROUP -> R.string.brand_group_error_unknown
    MeshmoGroupResult.CREATOR_ONLY, MeshmoGroupResult.CANNOT_REMOVE_CREATOR -> R.string.brand_group_error_creator_only
    MeshmoGroupResult.PEER_NOT_CONNECTED -> R.string.brand_group_error_not_connected
    MeshmoGroupResult.PEER_IDENTITY_UNKNOWN -> R.string.brand_group_error_identity_unknown
    MeshmoGroupResult.ALREADY_MEMBER -> R.string.brand_group_error_already_member
    MeshmoGroupResult.GROUP_FULL -> R.string.brand_group_error_full
    MeshmoGroupResult.INVITE_FAILED, MeshmoGroupResult.MEMBER_NOT_FOUND, MeshmoGroupResult.ROTATE_FAILED,
    MeshmoGroupResult.SEND_FAILED -> R.string.brand_group_error_invite
}

/** What MeshmoGroups answered, in words. */
internal fun brandGroupMessage(context: Context, result: MeshmoGroupResult, person: String = ""): String =
    brandGroupMessageID(result)?.let { context.getString(it, person) }.orEmpty()

/** The groups of this phone, read off the main thread the first time. */
@Composable
internal fun rememberBrandGroups(): List<MeshmoGroup> {
    val context = LocalContext.current.applicationContext
    val groups by produceState(emptyList<MeshmoGroup>(), context) {
        // The debug demo runs without any store.
        if (BrandDemo.active) return@produceState
        withContext(Dispatchers.IO) { MeshmoGroups.groups(context) }.collect { value = it }
    }
    return groups
}

/** The group behind [conversationID], kept current; null for any other conversation. */
@Composable
fun rememberBrandGroup(conversationID: String): MeshmoGroup? {
    if (!MeshmoGroups.isConversation(conversationID)) return null
    return rememberBrandGroups().firstOrNull { it.conversationID == conversationID }
}

@Composable
private fun rememberPeople(viewModel: ChatViewModel): List<BrandGroupPerson> {
    val connected by viewModel.connectedPeers.collectAsStateWithLifecycle()
    val nicknames by viewModel.peerNicknames.collectAsStateWithLifecycle()
    return remember(connected, nicknames) {
        BrandGroupRules.people(
            connected = connected,
            nicknames = nicknames,
            myPeerID = viewModel.myPeerID,
            isBlocked = { runCatching { viewModel.privateChatManager.isPeerBlocked(it) }.getOrDefault(false) },
            capable = { viewModel.getMeshPeerInfo(it)?.capabilities?.contains(PeerCapabilities.GROUPS) == true },
        )
    }
}

// Home

/** The group mark on a forest paper note, where a person has their initial. */
@Composable
internal fun BrandGroupMark(size: Dp) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size)) {
        Image(
            painter = painterResource(if (brandIsDark()) R.drawable.passmot_billet_foret_1_dark else R.drawable.passmot_billet_foret_1),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(size).rotate(-3f),
        )
        Icon(Icons.Filled.Groups, contentDescription = null, tint = BrandPalette.Apricot, modifier = Modifier.size(size * 0.5f))
    }
}

/** A private group among the conversations of home. Groups have no swipe actions, as on iPhone. */
@Composable
internal fun BrandGroupRow(
    group: MeshmoGroup,
    conversation: ConversationSummary?,
    last: BitchatMessage?,
    myNickname: String?,
    dark: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    val unread = conversation?.unreadCount ?: 0
    val time = conversation?.latestMessageAt ?: 0L
    val previewFormat = stringResource(R.string.brand_rooms_preview)
    val preview = BrandGroupRules.preview(last, myNickname) { sender, text -> String.format(previewFormat, sender, text) }
        ?: conversation?.latestMessagePreview?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.brand_rooms_no_message)
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = 72.dp)
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            BrandGroupMark(48.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = group.name,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 16.sp,
                    fontWeight = if (unread > 0) FontWeight.ExtraBold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = preview,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (time > 0) {
                    Text(
                        text = shortTime(time),
                        color = if (unread > 0) BrandPalette.Rust else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = if (unread > 0) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
                if (unread > 0) {
                    UnreadBadge(unread)
                } else {
                    Text(
                        text = stringResource(R.string.brand_group_tag, group.members.size),
                        color = if (dark) BrandPalette.Apricot else BrandPalette.Rust,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (showDivider) RowDivider()
    }
}

/**
 * First line of the people sheet ("Write"): a private group starts where people are picked.
 * [onCreated] gets the new group's conversation.
 */
@Composable
fun BrandNewGroupRow(viewModel: ChatViewModel, onCreated: (String) -> Unit) {
    var showSheet by remember { mutableStateOf(false) }
    val dark = brandIsDark()
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showSheet = true }
                .heightIn(min = 60.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            BrandGroupMark(44.dp)
            Text(
                text = stringResource(R.string.brand_group_new),
                color = if (dark) BrandPalette.Mint else BrandPalette.Forest,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(
            thickness = 1.dp,
            color = if (dark) Color.White.copy(alpha = 0.1f) else BrandPalette.Forest.copy(alpha = 0.12f),
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    if (showSheet) {
        BrandNewGroupSheet(viewModel, onDismiss = { showSheet = false }, onCreated = onCreated)
    }
}

// Building blocks of the two sheets

@Composable
private fun GroupLabel(text: String) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        color = SettingsMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp).semantics { heading() },
    )
}

@Composable
private fun GroupNote(text: String, color: Color = SettingsMuted) {
    Text(text = text, fontSize = 13.sp, lineHeight = 17.sp, color = color, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
}

@Composable
private fun PersonLine(
    name: String,
    subtitle: String?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    val dark = brandIsDark()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Box(Modifier.alpha(if (enabled) 1f else 0.4f)) { BrandNote(name = name, size = 40.dp) }
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (!enabled) SettingsMuted else if (dark) BrandPalette.Ivory else BrandPalette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) Text(text = subtitle, fontSize = 13.sp, color = SettingsMuted)
        }
        trailing()
    }
}

/** A sheet under the forest band: [content] scrolls beneath the band's torn edge. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val dark = brandIsDark()
    val density = LocalDensity.current
    var bandHeight by remember { mutableStateOf(0.dp) }
    BitchatBottomSheet(onDismissRequest = onDismiss) {
        Box(Modifier.fillMaxSize().background(if (dark) BrandPalette.Night else BrandPalette.Ivory)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(remember { ScrollState(0) })
                    .padding(top = bandHeight, bottom = 32.dp),
                content = content,
            )
            Box(Modifier.onSizeChanged { bandHeight = with(density) { it.height.toDp() } }) {
                SettingsBand(title, dark, onClose = onDismiss)
            }
        }
    }
}

// New group

/**
 * Creating a private group from home: a name, and who to invite among the people in range.
 * [onCreated] gets the new group's conversation once the sheet closes.
 */
@Composable
fun BrandNewGroupSheet(viewModel: ChatViewModel, onDismiss: () -> Unit, onCreated: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val dark = brandIsDark()
    val scope = rememberCoroutineScope()
    val people = rememberPeople(viewModel)
    var name by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var problem by remember { mutableStateOf<String?>(null) }
    /** The group once it exists; invitations that were refused stay on screen. */
    var created by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val trimmed = name.trim()
    val close = {
        onDismiss()
        created?.let(onCreated)
        Unit
    }

    GroupSheet(stringResource(R.string.brand_group_new), close) {
        GroupLabel(stringResource(R.string.brand_group_name))
        OutlinedTextField(
            value = name,
            onValueChange = { name = BrandGroupRules.clippedName(it) },
            enabled = created == null && !busy,
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )

        GroupLabel(stringResource(R.string.brand_group_invite))
        if (people.isEmpty()) {
            GroupNote(stringResource(R.string.brand_group_nobody))
        } else {
            SettingsCard(dark) {
                people.forEachIndexed { index, person ->
                    val isChosen = person.peerID in chosen
                    val canChoose = person.supportsGroups && created == null && !busy
                    PersonLine(
                        name = person.name,
                        subtitle = if (person.supportsGroups) null else stringResource(R.string.brand_group_unsupported),
                        enabled = person.supportsGroups,
                        modifier = Modifier
                            .clickable(enabled = canChoose, role = Role.Checkbox) {
                                chosen = when {
                                    isChosen -> chosen - person.peerID
                                    chosen.size < BrandGroupRules.MAX_INVITED -> chosen + person.peerID
                                    else -> chosen
                                }
                            }
                            .semantics { selected = isChosen },
                    ) {
                        if (person.supportsGroups) {
                            Icon(
                                imageVector = if (isChosen) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (isChosen) SettingsRust else SettingsMuted,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    if (index < people.lastIndex) SettingsDivider()
                }
            }
        }
        GroupNote(stringResource(R.string.brand_group_note))
        problem?.let { GroupNote(it, SettingsDanger) }

        Button(
            onClick = {
                if (created != null) {
                    close()
                } else {
                    busy = true
                    val invited = people.filter { it.peerID in chosen }
                    scope.launch {
                        val (conversation, problems) = withContext(Dispatchers.IO) { createGroup(context, trimmed, invited) }
                        busy = false
                        created = conversation
                        problem = problems.joinToString("\n").takeIf { it.isNotEmpty() }
                        if (conversation != null && problems.isEmpty()) close()
                    }
                }
            },
            enabled = trimmed.isNotEmpty() && !busy,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Forest, contentColor = BrandPalette.Ivory),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).heightIn(min = 52.dp),
        ) {
            Text(
                text = stringResource(if (created == null) R.string.brand_group_create else R.string.brand_group_open),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Creates the group, then invites each person. Returns its conversation and what went wrong. */
private fun createGroup(context: Context, name: String, invited: List<BrandGroupPerson>): Pair<String?, List<String>> {
    // The debug demo runs without any store.
    if (BrandDemo.active) return null to listOf(brandGroupMessage(context, MeshmoGroupResult.CREATE_FAILED))
    val (result, group) = MeshmoGroups.create(context, name)
    if (group == null) return null to listOf(brandGroupMessage(context, result))
    val problems = invited.mapNotNull { person ->
        MeshmoGroups.invite(context, group.groupID, person.peerID)
            .takeIf { it != MeshmoGroupResult.OK }
            ?.let { brandGroupMessage(context, it, person.name) }
    }
    return group.conversationID to problems
}

// Group page

/** An open group's page: who is in it, inviting someone in range, and leaving. */
@Composable
fun BrandGroupSheet(viewModel: ChatViewModel, conversationID: String, onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val dark = brandIsDark()
    val scope = rememberCoroutineScope()
    val group = rememberBrandGroup(conversationID)
    val people = rememberPeople(viewModel)
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val myFingerprint = remember { runCatching { viewModel.meshService.getIdentityFingerprint() }.getOrDefault("") }

    GroupSheet(group?.name.orEmpty(), onDismiss) {
        if (group == null) return@GroupSheet
        val members = BrandGroupRules.members(group)
        GroupLabel(stringResource(R.string.brand_group_members))
        SettingsCard(dark) {
            members.forEachIndexed { index, member ->
                PersonLine(
                    name = member.name,
                    subtitle = if (member.isCreator) stringResource(R.string.brand_group_creator) else null,
                    enabled = true,
                )
                if (index < members.lastIndex) SettingsDivider()
            }
        }

        GroupLabel(stringResource(R.string.brand_group_invite_title))
        val candidates = people.filterNot { BrandGroupRules.isMember(group, it.peerID) }
        when {
            group.creatorFingerprint != myFingerprint -> GroupNote(stringResource(R.string.brand_group_creator_only))
            candidates.isEmpty() -> GroupNote(stringResource(R.string.brand_group_nobody))
            else -> SettingsCard(dark) {
                candidates.forEachIndexed { index, person ->
                    PersonLine(
                        name = person.name,
                        subtitle = if (person.supportsGroups) null else stringResource(R.string.brand_group_unsupported),
                        enabled = person.supportsGroups,
                    ) {
                        if (person.supportsGroups) {
                            Button(
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) { MeshmoGroups.invite(context, group.groupID, person.peerID) }
                                        busy = false
                                        failed = result != MeshmoGroupResult.OK
                                        message = if (failed) brandGroupMessage(context, result, person.name)
                                        else context.getString(R.string.brand_group_invited, person.name, group.name)
                                    }
                                },
                                enabled = !busy,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SettingsRust,
                                    contentColor = if (dark) BrandPalette.Ink else Color.White,
                                ),
                                modifier = Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.brand_group_invite_action), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (index < candidates.lastIndex) SettingsDivider()
                }
            }
        }
        message?.let { GroupNote(it, if (failed) SettingsDanger else SettingsMuted) }

        OutlinedButton(
            onClick = { confirmLeave = true },
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.5.dp, SettingsDanger),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = SettingsDanger),
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp).heightIn(min = 52.dp),
        ) {
            Text(stringResource(R.string.brand_group_leave), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        GroupNote(stringResource(R.string.brand_group_leave_note))
    }

    if (confirmLeave && group != null) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.brand_group_leave_title)) },
            text = { Text(stringResource(R.string.brand_group_leave_note)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    scope.launch {
                        // Leaving also closes the group's conversation (MeshmoGroups).
                        withContext(Dispatchers.IO) { MeshmoGroups.leave(context, group.groupID) }
                        onDismiss()
                    }
                }) {
                    Text(stringResource(R.string.brand_group_leave), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

// Conversation

/**
 * Header of a group's conversation: back, the group mark, its name and how it is protected.
 * The name and the people button open the group's page. Opening the conversation marks it read:
 * a group has no read receipts to do it.
 */
@Composable
fun BrandGroupChatHeader(viewModel: ChatViewModel, group: MeshmoGroup, height: Dp, onBack: () -> Unit) {
    var showGroup by remember { mutableStateOf(false) }
    val conversation = group.conversationID
    LaunchedEffect(conversation) { viewModel.setConversationRead(conversation, true) }

    BrandGroupHeader(name = group.name, height = height, onBack = onBack, onShowGroup = { showGroup = true }) {
        IconButton(onClick = { showGroup = true }) {
            Icon(Icons.Filled.Group, contentDescription = stringResource(R.string.brand_group_manage), tint = MaterialTheme.colorScheme.primary)
        }
    }
    if (showGroup) BrandGroupSheet(viewModel, conversation, onDismiss = { showGroup = false })
}
