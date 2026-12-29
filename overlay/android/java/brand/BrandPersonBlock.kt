package com.bitchat.android.brand

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.mesh.PeerFingerprintManager
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.services.ContactDirectory
import com.bitchat.android.services.ContactIdentityResolver
import com.bitchat.android.ui.ChatViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * The conversation with a person blocked by Bluetooth. bitchat refuses to start it, closes the
 * sheet at once and writes why in the public room, out of sight. Here it opens to be read, with
 * who is blocked and "Unblock" in place of the composer. The block itself does not change.
 */
object BrandPersonBlock {
    private val _changes = MutableStateFlow(0)

    /** Moves when Meshmo changes bitchat's list, which cannot be observed. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    fun changed() = _changes.update { it + 1 }

    /** Lifts the block on [peerID], under every fingerprint bitchat would find it by. */
    fun unblock(viewModel: ChatViewModel, peerID: String) {
        fingerprints(peerID).forEach(viewModel.brandBlockLists::removeBlockedUser)
        changed()
    }

    /** The places PrivateChatManager.isPeerBlocked looks in. */
    private fun fingerprints(peerID: String): Set<String> = setOfNotNull(
        PeerFingerprintManager.getInstance().getFingerprintForPeer(peerID),
        ContactIdentityResolver.fingerprintFromContactConversationId(ContactDirectory.canonicalConversationId(peerID)),
        ContactDirectory.resolve(peerID).noisePublicKey?.let { ContactIdentityResolver.fingerprintHex(it) },
    )
}

/** Whether [peerID] is blocked, kept in step while the conversation is open. */
@Composable
fun rememberBrandPersonBlocked(peerID: String, viewModel: ChatViewModel): Boolean {
    val changes by BrandPersonBlock.changes.collectAsStateWithLifecycle()
    return remember(peerID, changes, viewModel) { viewModel.privateChatManager.isPeerBlocked(peerID) }
}

/** Starts the conversation, or only loads its messages while the person is [blocked]. */
@Composable
fun BrandStartPrivateChat(peerID: String, blocked: Boolean, viewModel: ChatViewModel) {
    val stillBlocked by rememberUpdatedState(blocked)
    LaunchedEffect(peerID, blocked) {
        if (!blocked) {
            viewModel.startPrivateChat(peerID)
            return@LaunchedEffect
        }
        try {
            // Not cancelled halfway: messages arriving after the release would stay in memory.
            withContext(NonCancellable + Dispatchers.IO) { AppStateStore.loadPrivateConversationHistory(peerID) }
            awaitCancellation()
        } finally {
            // bitchat releases the messages of the selected chat only, and a blocked one is never selected.
            if (stillBlocked) AppStateStore.releasePrivateConversationHistory(peerID)
        }
    }
}

/** Replaces the composer while the person is blocked. */
@Composable
fun BrandPersonBlockedBar(peerID: String, viewModel: ChatViewModel, name: String) {
    BrandBlockedBar(name) { BrandPersonBlock.unblock(viewModel, peerID) }
}
