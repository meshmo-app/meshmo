package com.bitchat.android.brand

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.LocalSheetDismiss
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.ui.ChatViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Local aliases, as iOS offers them in the fingerprint screen: a name I give someone, kept on
 * this phone only, by their fingerprint, or by the conversation itself for someone known by
 * antenna only. It replaces their own nickname in the conversation list, the conversation
 * header and the people list; the public room keeps theirs.
 */
object BrandAliases {
    private const val PREFS = "meshmo_aliases"
    private val _aliases = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Alias by lowercase fingerprint, or by antenna conversation ("lxmf_…"). */
    val aliases: StateFlow<Map<String, String>> = _aliases
    @Volatile private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            _aliases.value = prefs(context).all.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap()
            loaded = true
        }
    }

    /** A blank alias removes it. */
    fun set(context: Context, fingerprint: String, alias: String) {
        load(context)
        val key = fingerprint.lowercase()
        val clean = BrandAliasRules.clean(alias)
        // The debug demo shares this file with the app: its names stay in memory.
        if (!BrandDemo.active) {
            val editor = prefs(context).edit()
            if (clean.isEmpty()) editor.remove(key) else editor.putString(key, clean)
            editor.apply()
        }
        _aliases.value = if (clean.isEmpty()) _aliases.value - key else _aliases.value + (key to clean)
    }

    /** "Erase everything" (BrandSettings.kt). */
    fun wipe(context: Context) {
        prefs(context).edit().clear().apply()
        _aliases.value = emptyMap()
    }

    /** The alias of [peerID], if any. Pass the collected [aliases] so the caller recomposes. */
    fun of(viewModel: ChatViewModel, peerID: String, aliases: Map<String, String>): String? {
        if (aliases.isEmpty()) return null
        if (MeshmoLxmfLinkRules.isLxmfOnlyContact(peerID)) return aliases[peerID]
        val fingerprint = runCatching { viewModel.getPeerFingerprintForDisplay(peerID) }.getOrNull() ?: return null
        return aliases[fingerprint.lowercase()]
    }

    /** The alias of an antenna conversation, once [load] has run. */
    fun nameOf(contact: String): String? =
        if (MeshmoLxmfLinkRules.isLxmfOnlyContact(contact)) _aliases.value[contact] else null

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

object BrandAliasRules {
    /** Same limit as a nickname, in characters as a person counts them. */
    const val MAX_LENGTH = BrandNicknames.MAX_LENGTH

    fun clean(alias: String): String = alias.trim().replace(Regex("\\s+"), " ").let { NicknameWire.take(it, MAX_LENGTH) }
}

/** The aliases, loaded once, for screens that show names. */
@Composable
fun rememberBrandAliases(): Map<String, String> {
    val context = LocalContext.current
    LaunchedEffect(context) { BrandAliases.load(context) }
    val aliases by BrandAliases.aliases.collectAsStateWithLifecycle()
    return aliases
}

/**
 * The alias field of the fingerprint screen (SecurityVerificationSheet). Someone known by
 * antenna only has no fingerprint: their open conversation stands for them.
 */
@Composable
fun BrandAliasField(fingerprint: String?, accent: Color) {
    val open by AppStateStore.selectedPrivateChatPeer.collectAsStateWithLifecycle()
    AliasField(fingerprint ?: open?.takeIf(MeshmoLxmfLinkRules::isLxmfOnlyContact) ?: return, accent)
}

@Composable
private fun AliasField(fingerprint: String, accent: Color) {
    val context = LocalContext.current
    var draft by remember(fingerprint) {
        BrandAliases.load(context)
        mutableStateOf(BrandAliases.aliases.value[fingerprint.lowercase()].orEmpty())
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.brand_alias_title),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = accent.copy(alpha = 0.8f),
        )
        OutlinedTextField(
            value = draft,
            onValueChange = { value ->
                draft = NicknameWire.take(value, BrandAliasRules.MAX_LENGTH)
                BrandAliases.set(context, fingerprint, draft)
            },
            placeholder = { Text(stringResource(R.string.brand_alias_placeholder)) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(R.string.brand_alias_hint),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Leaving the fingerprint screen, as on iOS: its close button and Back return to the
 * conversation, a swipe down leaves for home.
 */
object BrandProfileExit {
    @Volatile private var toConversation = false

    /** The close button or Back. */
    fun closingToConversation() {
        toConversation = true
    }

    /** After the sheet is gone. */
    fun dismissed(viewModel: ChatViewModel) {
        val swiped = !toConversation
        toConversation = false
        if (swiped && viewModel.privateChatSheetPeer.value != null) {
            viewModel.hidePrivateChatSheet()
            viewModel.endPrivateChat()
        }
    }
}

/** Back on the fingerprint screen returns to the conversation. */
@Composable
fun BrandProfileBackToConversation() {
    val dismiss = LocalSheetDismiss.current ?: return
    BackHandler {
        BrandProfileExit.closingToConversation()
        dismiss()
    }
}
