package com.bitchat.android.brand

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.BitchatBottomSheet
import com.bitchat.android.core.ui.component.sheet.LocalSheetDismiss
import com.bitchat.android.ui.ChatHeaderHeight
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.theme.ChatVisualTokens
import com.bitchat.android.ui.theme.MessageBodyTextStyle
import kotlinx.coroutines.launch

/** Every request behind one row of home, whatever their number: who, never what they wrote. */
@Composable
internal fun BrandRequestsRow(requests: List<MeshmoRequest>, onClick: () -> Unit) {
    val named = requests.firstOrNull { it.name != null }?.name
    val others = requests.size - 1
    RequestRow(
        note = R.drawable.passmot_billet_abricot_1,
        mark = requests.size.toString(),
        title = stringResource(R.string.brand_requests_title),
        subtitle = when {
            named == null -> pluralStringResource(R.plurals.brand_requests_unknown, requests.size, requests.size)
            others == 0 -> named
            else -> pluralStringResource(R.plurals.brand_requests_and_others, others, named, others)
        },
        timeMs = requests.maxOf { it.latestMs },
        isNew = requests.any { !it.seen },
        onClick = onClick,
    )
}

/**
 * The people who wrote by antenna without being in my contacts, then the messages of the one
 * picked, to accept, delete or block. [onOpen] gets the conversation once accepted.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandRequestsSheet(viewModel: ChatViewModel, onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val requests by MeshmoRequests.all.collectAsStateWithLifecycle()
    // The dots stay while the list is on screen, for what was new when it opened.
    val newOnes = remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(requests) {
        newOnes.value += requests.filter { !it.seen }.map { it.address }
        MeshmoRequests.markSeen(context)
    }
    var picked by remember { mutableStateOf<MeshmoRequest?>(null) }
    var deciding by remember { mutableStateOf(false) }

    BitchatBottomSheet(onDismissRequest = onDismiss) {
        val close = LocalSheetDismiss.current ?: onDismiss
        LaunchedEffect(requests.isEmpty(), deciding) {
            if (requests.isEmpty() && !deciding) close()
        }
        Column(Modifier.fillMaxSize().background(brandShades.page)) {
            // The latest version: more messages may come while this one is read.
            val request = picked?.let { old -> requests.firstOrNull { it.address == old.address } ?: old.takeIf { deciding } }
            if (request == null) {
                RequestList(requests, newOnes.value, onBack = close, onPick = { picked = it })
            } else {
                BackHandler(enabled = !deciding) { picked = null }
                RequestScreen(
                    viewModel = viewModel,
                    request = request,
                    deciding = deciding,
                    onDeciding = { deciding = it },
                    onBack = { if (!deciding) picked = null },
                    onDone = { picked = null },
                    onOpen = { onDismiss(); onOpen(it) },
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.RequestList(
    requests: List<MeshmoRequest>,
    newOnes: Set<String>,
    onBack: () -> Unit,
    onPick: (MeshmoRequest) -> Unit,
) {
    BrandHeaderRow(ChatHeaderHeight, onBack, stringResource(R.string.brand_header_back_home), actions = {}) {
        HeaderTitle(stringResource(R.string.brand_requests_title), stringResource(R.string.brand_requests_subtitle))
    }
    Column(
        Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(top = 8.dp, bottom = 24.dp),
    ) {
        requests.forEachIndexed { index, request ->
            RequestRow(
                note = requestNote(request),
                mark = requestMark(request),
                title = request.name ?: stringResource(R.string.brand_request_unknown),
                subtitle = if (request.name != null) stringResource(R.string.brand_request_spoke)
                    else stringResource(R.string.brand_request_address, BrandBlockedRules.shortKey(request.address)),
                timeMs = request.latestMs,
                isNew = request.address in newOnes,
                onClick = { onPick(request) },
            )
            if (index < requests.lastIndex) RowDivider()
        }
        Box(Modifier.padding(horizontal = 20.dp, vertical = 20.dp)) {
            SettingsNote(stringResource(R.string.brand_requests_note))
        }
    }
}

@Composable
private fun ColumnScope.RequestScreen(
    viewModel: ChatViewModel,
    request: MeshmoRequest,
    deciding: Boolean,
    onDeciding: (Boolean) -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var failed by remember(request.address) { mutableStateOf(false) }

    /** [action] gives false when nothing could be stored; the request is then still there. */
    fun decide(action: suspend () -> Boolean) {
        if (deciding) return
        onDeciding(true)
        failed = false
        scope.launch {
            if (action()) onDone() else failed = true
            onDeciding(false)
        }
    }

    BrandHeaderRow(ChatHeaderHeight, onBack, stringResource(R.string.brand_header_back), actions = {}) {
        PaperMark(requestNote(request), requestMark(request), 38.dp)
        HeaderTitle(
            title = request.name ?: stringResource(R.string.brand_request_unknown),
            subtitle = stringResource(R.string.brand_dm_status_antenna),
            locked = true,
        )
    }
    val scroll = rememberScrollState()
    Column(
        verticalArrangement = Arrangement.spacedBy(ChatVisualTokens.MessageItemSpacing),
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(scroll)
            // The margins of a conversation, so nothing moves once the request is accepted.
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
    ) {
        request.messages.forEach { RequestBubble(it) }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .navigationBarsPadding()
            .padding(12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(brandShades.card)
            .border(1.dp, brandShades.line, RoundedCornerShape(20.dp))
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
    ) {
        Text(
            text = request.name?.let { stringResource(R.string.brand_request_wants, it) }
                ?: stringResource(R.string.brand_request_wants_unknown),
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = brandShades.text,
        )
        Text(
            text = stringResource(if (request.name != null) R.string.brand_request_about else R.string.brand_request_about_unknown),
            fontSize = 15.sp,
            lineHeight = 20.sp,
            color = SettingsMuted,
        )
        if (failed) SettingsNote(stringResource(R.string.brand_blocked_failed), color = SettingsDanger)
        Button(
            onClick = {
                decide {
                    val conversation = MeshmoRequests.accept(context, request)
                    if (conversation != null) onOpen(conversation)
                    conversation != null
                }
            },
            enabled = !deciding,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = SettingsForest,
                contentColor = if (brandIsDark()) MaterialTheme.colorScheme.onPrimary else BrandPalette.Ivory,
            ),
            modifier = Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.brand_request_accept), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        Row(Modifier.fillMaxWidth()) {
            RequestChoice(stringResource(R.string.brand_swipe_delete), SettingsForest, !deciding, Modifier.weight(1f)) {
                decide { MeshmoRequests.delete(context, request); true }
            }
            RequestChoice(stringResource(R.string.brand_request_block), SettingsDanger, !deciding, Modifier.weight(1f)) {
                decide { MeshmoRequests.block(context, viewModel, request) }
            }
        }
    }
}

@Composable
private fun RequestChoice(label: String, color: Color, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp)) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = color)
    }
}

/** Their words as in a conversation: plain paper, the time after the last one. */
@Composable
private fun RequestBubble(message: MeshmoRequest.Message) {
    val colors = brandBubbleColors(isSelf = false, MaterialTheme.colorScheme)
    val corner = ChatVisualTokens.BubbleCornerRadius
    val shape = RoundedCornerShape(topStart = corner, topEnd = corner, bottomEnd = corner, bottomStart = ChatVisualTokens.BubbleTailRadius)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .widthIn(max = maxWidth * ChatVisualTokens.BubbleMaxWidthFraction)
                .border(1.dp, colors.border, shape)
                .background(colors.fill, shape)
                .padding(horizontal = ChatVisualTokens.BubblePaddingHorizontal, vertical = ChatVisualTokens.BubblePaddingVertical),
        ) {
            SelectionContainer {
                Text(
                    text = buildAnnotatedString {
                        append(message.text)
                        withStyle(SpanStyle(color = colors.meta, fontSize = ChatVisualTokens.SystemTimeFontSize)) {
                            append("  ${shortTime(message.timeMs)}")
                        }
                    },
                    style = MessageBodyTextStyle,
                    color = colors.text,
                )
            }
        }
    }
}

@Composable
private fun HeaderTitle(title: String, subtitle: String, locked: Boolean = false) {
    Column {
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (locked) Icon(Icons.Filled.Lock, contentDescription = null, tint = BrandPalette.Apricot, modifier = Modifier.size(12.dp))
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A row in the look of the conversations, with a dot rather than a count when [isNew]. */
@Composable
private fun RequestRow(
    @DrawableRes note: Int,
    mark: String,
    title: String,
    subtitle: String,
    timeMs: Long,
    isNew: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 72.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        PaperMark(note, mark, 48.dp)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 16.sp,
                fontWeight = if (isNew) FontWeight.ExtraBold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = shortTime(timeMs),
                color = if (isNew) brandShades.rust else MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = if (isNew) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (isNew) {
                val spoken = stringResource(R.string.brand_request_new)
                Box(
                    Modifier
                        .clearAndSetSemantics { contentDescription = spoken }
                        .size(12.dp)
                        .background(BrandPalette.Apricot, CircleShape),
                )
            }
        }
    }
}

private fun requestMark(request: MeshmoRequest): String = request.name?.trim()?.firstOrNull()?.uppercase() ?: "?"

/** Always apricot, so a request never looks like a contact's forest note; the cut follows the address. */
@DrawableRes
private fun requestNote(request: MeshmoRequest): Int = when (brandNoteVariant(request.address) % 3) {
    0 -> R.drawable.passmot_billet_abricot_1
    1 -> R.drawable.passmot_billet_abricot_2
    else -> R.drawable.passmot_billet_abricot_3
}

@Composable
private fun PaperMark(@DrawableRes note: Int, mark: String, size: Dp) {
    // The row already says how many or who.
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size).clearAndSetSemantics {}) {
        Image(
            painter = painterResource(note),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(size).rotate(-4f),
        )
        Text(mark, color = BrandPalette.Ink, fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.Bold)
    }
}
