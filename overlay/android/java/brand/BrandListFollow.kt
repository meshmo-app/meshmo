package com.bitchat.android.brand

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp

/** A smaller nudge than this still counts as being at the newest message. */
internal val BrandBottomTolerance = 48.dp

/**
 * Tells whether new messages should keep a reversed list at the bottom: yes once its newest message
 * is in view, no once a scroll leaves it. An arrival also moves the newest message out of view, for
 * one frame and without a scroll, so that alone changes nothing.
 */
internal suspend fun LazyListState.brandFollowsBottom(tolerancePx: Float, onChange: (Boolean) -> Unit) {
    var wasScrolling = false
    snapshotFlow {
        val atBottom = firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset <= tolerancePx
        isScrollInProgress to atBottom
    }.collect { (scrolling, atBottom) ->
        if (atBottom) onChange(true) else if (scrolling || wasScrolling) onChange(false)
        wasScrolling = scrolling
    }
}
