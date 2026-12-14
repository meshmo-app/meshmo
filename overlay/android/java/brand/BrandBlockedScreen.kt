package com.bitchat.android.brand

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.ui.ChatViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everyone blocked. Called on the main thread, where upstream's lists are copied; the rest
 * is read off it.
 */
private suspend fun loadBlocked(people: BrandBlockedPeople): List<BrandBlockedEntry> {
    val nearby = runCatching { people.nearby() }.getOrNull() ?: return emptyList()
    return withContext(Dispatchers.IO) { runCatching { people.list(nearby) }.getOrDefault(emptyList()) }
}

/** The "Blocked people" row of the Messages section: title, hint, how many, chevron. */
@Composable
internal fun BlockedPeopleRow(viewModel: ChatViewModel, dark: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val generation by MeshmoLxmf.blockGeneration.collectAsStateWithLifecycle()
    val count by produceState<Int?>(null, generation) {
        value = loadBlocked(BrandBlockedPeople.of(context, viewModel)).size
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SettingsTitle(stringResource(R.string.brand_blocked_title), dark)
            SettingsNote(stringResource(R.string.brand_blocked_hint))
        }
        count?.let {
            Text(text = it.toString(), fontSize = 15.sp, color = SettingsMuted, modifier = Modifier.padding(start = 8.dp))
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = SettingsMuted, modifier = Modifier.size(22.dp))
    }
}

/**
 * The "Blocked people" settings page: upstream's Bluetooth and area blocks, then Meshmo's
 * antenna blocks, each with "Unblock" and an Undo snackbar on [snackbar], run in [scope] so
 * it outlives the page.
 */
@Composable
internal fun BlockedPeopleSettings(
    viewModel: ChatViewModel,
    dark: Boolean,
    snackbar: SnackbarHostState,
    scope: CoroutineScope,
) {
    val context = LocalContext.current
    val people = remember(viewModel) { BrandBlockedPeople.of(context, viewModel) }
    var entries by remember { mutableStateOf<List<BrandBlockedEntry>?>(null) }
    LaunchedEffect(people) { entries = loadBlocked(people) }

    val noName = stringResource(R.string.brand_blocked_no_name)
    val noNameAddress = stringResource(R.string.brand_blocked_no_name_address)
    val undo = stringResource(R.string.undo)
    val failed = stringResource(R.string.brand_blocked_failed)
    val unblockedFormat = stringResource(R.string.brand_blocked_unblocked)
    val unblock: (BrandBlockedEntry) -> Unit = { entry ->
        scope.launch {
            val done = withContext(Dispatchers.IO) { runCatching { people.unblock(entry) }.getOrDefault(false) }
            if (!done) {
                snackbar.showSnackbar(failed)
                return@launch
            }
            entries = entries?.minus(entry)
            val result = snackbar.showSnackbar(
                message = String.format(unblockedFormat, BrandBlockedRules.label(entry)),
                actionLabel = undo,
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                val back = withContext(Dispatchers.IO) { runCatching { people.reblock(entry) }.getOrDefault(false) }
                if (!back) snackbar.showSnackbar(failed)
                entries = loadBlocked(people)
            }
        }
    }

    Text(
        text = stringResource(R.string.brand_blocked_intro),
        fontSize = 14.sp,
        lineHeight = 19.sp,
        color = SettingsMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp),
    )

    val list = entries ?: return
    if (list.isEmpty()) {
        Text(
            text = stringResource(R.string.brand_blocked_empty),
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (dark) BrandPalette.Ivory else BrandPalette.Ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 40.dp),
        )
        return
    }
    val sections = listOf(
        R.string.brand_blocked_section_nearby to list.filter { it.nearby },
        R.string.brand_blocked_section_antenna to list.filter { !it.nearby },
    )
    sections.forEach { (title, items) ->
        if (items.isEmpty()) return@forEach
        SettingsSection(stringResource(title), dark) {
            items.forEachIndexed { index, entry ->
                if (index > 0) SettingsDivider()
                BlockedRow(
                    entry = entry,
                    title = BrandBlockedRules.title(entry, noName) { String.format(noNameAddress, it) },
                    dark = dark,
                    onUnblock = { unblock(entry) },
                )
            }
        }
    }
}

@Composable
private fun BlockedRow(entry: BrandBlockedEntry, title: String, dark: Boolean, onUnblock: () -> Unit) {
    val subtitle = when (entry.kind) {
        BrandBlockedEntry.Kind.ROOM -> stringResource(R.string.brand_blocked_room)
        BrandBlockedEntry.Kind.ANTENNA -> stringResource(R.string.brand_blocked_antenna)
        else -> BrandBlockedRules.shortKey(entry.key)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        BlockedAvatar(entry.name, 40.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = if (dark) BrandPalette.Ivory else BrandPalette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(text = subtitle, fontSize = 13.sp, color = SettingsMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        BrandOutlinedPill(
            text = stringResource(R.string.brand_blocked_unblock),
            description = stringResource(R.string.brand_blocked_unblock_cd, title),
            onClick = onUnblock,
        )
    }
}

/** Round avatar with the name's initial, or a silhouette without a name. */
@Composable
internal fun BlockedAvatar(name: String?, size: Dp) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(size).clip(CircleShape).background(BrandPalette.Apricot),
    ) {
        val initial = name?.trim()?.firstOrNull()?.uppercase()
        if (initial == null) {
            Icon(Icons.Filled.Person, contentDescription = null, tint = BrandPalette.Ink, modifier = Modifier.size(size * 0.55f))
        } else {
            Text(text = initial, color = BrandPalette.Ink, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Outlined pill button in forest, as on the antenna screens; at least 48 dp to touch. */
@Composable
internal fun BrandOutlinedPill(text: String, onClick: () -> Unit, description: String? = null, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        border = BorderStroke(1.5.dp, SettingsForest),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = SettingsForest),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
    ) {
        Text(text = text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}
