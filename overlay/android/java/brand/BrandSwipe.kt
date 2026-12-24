package com.bitchat.android.brand

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** One action on a torn paper note, revealed by swiping a conversation. */
data class PaperAction(
    val label: String,
    val icon: ImageVector,
    @DrawableRes val note: Int,
    val ink: Color,
    val onClick: () -> Unit,
)

private val NoteWidth = 92.dp
private val NoteHeight = 66.dp

/**
 * Signal-like swipe: dragging right reveals [startActions], dragging left reveals
 * [endActions]. A tap on an open row closes it instead of calling [onClick].
 */
@Composable
fun PaperSwipeRow(
    startActions: List<PaperAction>,
    endActions: List<PaperAction>,
    onClick: () -> Unit,
    /** The row itself. Its modifier gives screen readers the actions that others swipe for. */
    content: @Composable (onRowClick: () -> Unit, rowModifier: Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val startWidth = with(density) { (NoteWidth + 4.dp).toPx() * startActions.size + 8.dp.toPx() }
    val endWidth = with(density) { (NoteWidth + 4.dp).toPx() * endActions.size + 8.dp.toPx() }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    fun settle(target: Float) { scope.launch { offset.animateTo(target) } }

    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.matchParentSize().padding(horizontal = 4.dp),
        ) {
            // Only the side being revealed is drawn, so no note peeks out on the other side.
            if (offset.value > 0f) {
                startActions.forEachIndexed { index, action -> PaperNote(action, index) { settle(0f); action.onClick() } }
            }
            Spacer(Modifier.weight(1f))
            if (offset.value < 0f) {
                endActions.forEachIndexed { index, action -> PaperNote(action, index + 1) { settle(0f); action.onClick() } }
            }
        }
        Box(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .background(MaterialTheme.colorScheme.background)
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        scope.launch { offset.snapTo((offset.value + delta).coerceIn(-endWidth, startWidth)) }
                    },
                    onDragStopped = {
                        settle(
                            when {
                                offset.value > startWidth / 2 -> startWidth
                                offset.value < -endWidth / 2 -> -endWidth
                                else -> 0f
                            }
                        )
                    },
                )
        ) {
            content(
                { if (offset.value != 0f) settle(0f) else onClick() },
                Modifier.semantics {
                    customActions = (startActions + endActions).map { action ->
                        CustomAccessibilityAction(action.label) { action.onClick(); true }
                    }
                },
            )
        }
    }
}

@Composable
private fun PaperNote(action: PaperAction, index: Int, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .size(NoteWidth, NoteHeight)
            .rotate(if (index % 2 == 0) -2f else 1.5f)
            .clickable(onClickLabel = action.label, onClick = onClick),
    ) {
        Image(
            painter = painterResource(action.note),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.matchParentSize(),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(action.icon, contentDescription = null, tint = action.ink, modifier = Modifier.size(18.dp))
            Text(
                text = action.label,
                color = action.ink,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            )
        }
    }
}
