package com.bitchat.android.brand

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.bitchat.android.ui.theme.BitchatMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/** A back swipe travels at least this many times farther sideways than up or down. */
private const val HORIZONTAL_RATIO = 1.5f
/** Where a back swipe may start, from the left edge, and how far it must travel. */
private val EDGE_WIDTH = 28.dp
private val BACK_DISTANCE = 80.dp

internal class BrandBackSwipe(startX: Float, edgeWidth: Float, private val slop: Float, private val distance: Float) {
    private var cancelled = startX < 0 || startX > edgeWidth
    private var dragging = false

    fun move(x: Float, y: Float, pointers: Int = 1): Boolean {
        if (pointers != 1 || x < -slop || (abs(y) > slop && abs(y) > abs(x))) cancelled = true
        if (!cancelled && x > slop && x > abs(y) * HORIZONTAL_RATIO) dragging = true
        return !cancelled && dragging
    }

    fun release(x: Float, y: Float): Boolean = !cancelled && dragging && x >= distance && x > abs(y) * HORIZONTAL_RATIO
}

fun Modifier.brandEdgeSwipeBack(enabled: Boolean = true, onBack: () -> Unit): Modifier = composed {
    val callback by rememberUpdatedState(onBack)
    val density = LocalDensity.current
    val edge = with(density) { EDGE_WIDTH.toPx() }
    val distance = with(density) { BACK_DISTANCE.toPx() }
    pointerInput(enabled, edge, distance) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val swipe = BrandBackSwipe(down.position.x, edge, viewConfiguration.touchSlop, distance)
            var claimed = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (event.changes.size != 1 || change.isConsumed) break
                val movement = change.position - down.position
                if (!change.pressed) {
                    if (claimed) change.consume()
                    if (swipe.release(movement.x, movement.y)) callback()
                    break
                }
                if (swipe.move(movement.x, movement.y)) {
                    claimed = true
                    change.consume()
                }
            }
        }
    }
}

/** A release faster than this, in px per second, finishes the slide whatever the distance. */
private const val FLING_VELOCITY = 1000f

/**
 * Leaving a private chat (iOS BrandGestures.swift): the chat sheet goes out to the right,
 * toward home, instead of dropping down (up and down scroll the conversation). A drag from the
 * left edge carries it along; past a third of the width, on a quick flick, the back arrow or the
 * system back, it slides out while the shade over home fades, then the sheet is removed at once,
 * so the slide is the only move.
 */
@Stable
class BrandSlideAway internal constructor(private val scope: CoroutineScope, private val leave: () -> Unit) {
    internal val offset = Animatable(0f)
    internal var width = 0f
    private var leaving = false

    fun slideOut() {
        if (leaving) return
        leaving = true
        scope.launch {
            offset.animateTo(width, tween(BitchatMotion.EMPHASIZED_MS, easing = FastOutSlowInEasing))
            leave()
        }
    }

    /** The shade over home, fading as the sheet leaves. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun scrim(): Color {
        val shade = BottomSheetDefaults.ScrimColor
        val gone = if (width > 0f) (offset.value / width).coerceIn(0f, 1f) else 0f
        return shade.copy(alpha = shade.alpha * (1f - gone))
    }

    internal fun follow(distance: Float) {
        if (!leaving) scope.launch { offset.snapTo(distance.coerceAtLeast(0f)) }
    }

    internal fun settleBack() {
        if (!leaving) scope.launch { offset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) }
    }
}

@Composable
fun rememberBrandSlideAway(leave: () -> Unit): BrandSlideAway {
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(leave)
    return remember(scope) { BrandSlideAway(scope) { current() } }
}

/** On the sheet: it moves with the slide. */
fun Modifier.brandSlideAway(slide: BrandSlideAway): Modifier =
    onSizeChanged { slide.width = it.width.toFloat() }.graphicsLayer { translationX = slide.offset.value }

/** On the sheet's content: the drag from the left edge that carries the sheet. */
fun Modifier.brandSlideAwayDrag(slide: BrandSlideAway): Modifier = composed {
    val edge = with(LocalDensity.current) { EDGE_WIDTH.toPx() }
    pointerInput(slide, edge) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // The distance needed to finish counts here, on release; the swipe only claims the drag.
            val swipe = BrandBackSwipe(down.position.x, edge, viewConfiguration.touchSlop, distance = 0f)
            val velocity = VelocityTracker()
            var claimed = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null || event.changes.size != 1 || change.isConsumed) {
                    // A second finger ends the drag: the sheet must not stay halfway.
                    if (claimed) slide.settleBack()
                    break
                }
                // The sheet moves under the finger, so its own shift is added back to get the
                // distance travelled on screen.
                val travelled = change.position.x - down.position.x + slide.offset.value
                velocity.addPosition(change.uptimeMillis, change.position.copy(x = travelled))
                if (!change.pressed) {
                    if (claimed) {
                        change.consume()
                        if (travelled > slide.width / 3 || velocity.calculateVelocity().x > FLING_VELOCITY) slide.slideOut()
                        else slide.settleBack()
                    }
                    break
                }
                if (swipe.move(travelled, change.position.y - down.position.y)) {
                    claimed = true
                    change.consume()
                    slide.follow(travelled)
                }
            }
        }
    }
}

/**
 * Around the messages and the composer of a private chat: reading never closes it. The sheet takes
 * whatever drag or momentum the list has no use for, so scrolling past the oldest message used to
 * drop the conversation. A pull down closes it only when it starts in the upper half and the list
 * has not moved since the finger landed. The header, outside of this, still pulls the sheet.
 */
fun Modifier.brandPullToClose(): Modifier = composed {
    val pull = remember { BrandPull() }
    pointerInput(pull) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            pull.begin(inUpperHalf = down.position.y < size.height / 2)
        }
    }
        .nestedScroll(pull)
        // The composer does not scroll: without this, a drag on it reaches the sheet.
        .draggable(rememberDraggableState { }, Orientation.Vertical)
}

private class BrandPull : NestedScrollConnection {
    private var closes = false

    fun begin(inUpperHalf: Boolean) {
        closes = inUpperHalf
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.y != 0f) closes = false
        return if (closes) Offset.Zero else available
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (closes) Velocity.Zero else available
}
