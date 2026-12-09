package com.bitchat.android.brand

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private val AntennaForest = Color(0xFF174B3C)
private val AntennaApricot = Color(0xFFF3A46B)
private val AntennaIvory = Color(0xFFF6F3EC)
private val AntennaInk = Color(0xFF102C23)

// Mast, head and two waves, from the approved mockup (viewBox 24 x 24, stroked).
private const val ICON_MAST = "M12 22V11"
private const val ICON_HEAD = "M12 6a2 2 0 1 0 0 4a2 2 0 1 0 0 -4"
private const val ICON_WAVES = "M7.8 12.2a6 6 0 0 1 0 -8.4M16.2 3.8a6 6 0 0 1 0 8.4"

/** The antenna symbol used on home, in lists and under messages. Tint it at the call site. */
@Composable
internal fun brandAntennaIcon(): ImageVector = remember {
    ImageVector.Builder(
        name = "BrandAntenna",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        listOf(ICON_MAST, ICON_HEAD, ICON_WAVES).forEach { path ->
            addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.2f,
                strokeLineCap = StrokeCap.Round,
            )
        }
    }.build()
}

private const val WAVES = "M210 40a30 30 0 0 1 0 44M228 26a52 52 0 0 1 0 72M246 12a74 74 0 0 1 0 100"

/**
 * A phone linked to an antenna that transmits far away. Drawn in the mockup's 320 x 170
 * space and scaled to fit, like the drawings of the info page.
 */
@Composable
internal fun BrandAntennaDrawing(description: String, modifier: Modifier = Modifier) {
    val waves = remember { PathParser().parsePathString(WAVES).toPath() }
    Canvas(
        modifier
            .widthIn(max = 320.dp)
            .fillMaxWidth()
            .aspectRatio(320f / 170f)
            .semantics { contentDescription = description },
    ) {
        scale(size.width / 320f, pivot = Offset.Zero) {
            // Phone and its screen.
            drawRoundRect(AntennaForest, Offset(30f, 40f), Size(54f, 100f), CornerRadius(10f))
            drawRoundRect(AntennaIvory, Offset(38f, 52f), Size(38f, 66f), CornerRadius(4f))
            // Bluetooth link.
            drawLine(
                AntennaForest, Offset(94f, 90f), Offset(128f, 90f), strokeWidth = 3f, cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 8f)),
            )
            // Radio box, its display and mast.
            drawRoundRect(AntennaApricot, Offset(138f, 76f), Size(62f, 64f), CornerRadius(8f))
            drawRoundRect(AntennaInk, Offset(148f, 88f), Size(42f, 22f), CornerRadius(3f))
            drawLine(AntennaInk, Offset(184f, 76f), Offset(184f, 22f), strokeWidth = 5f, cap = StrokeCap.Round)
            drawCircle(AntennaInk, 6f, Offset(184f, 20f))
            // Waves going far.
            drawPath(waves, AntennaForest, style = Stroke(4f, cap = StrokeCap.Round))
        }
    }
}
