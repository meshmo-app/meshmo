package com.bitchat.android.brand

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

// "Passage ouvert" logo: two offset bubbles with an empty center.
// Paths come from the reference pack (viewBox 272 x 216).
private const val LEFT_BUBBLE = "M52 16H140C162 16 180 34 180 56H144C110 56 84 82 84 116V128H66C56 142 46 150 30 150C36 143 39 135 40 128C24 124 16 111 16 94V52C16 32 32 16 52 16Z"
private const val RIGHT_BUBBLE = "M196 72H220C240 72 256 88 256 108V144C256 160 246 174 232 180C234 188 238 195 242 200C226 200 216 193 208 184H138C118 184 102 168 100 144H142C172 144 196 120 196 90Z"

/** Two-color logo: theme primary (ivory on the forest band) for the left bubble, apricot for the right one. */
@Composable
fun passmotLogo(onForest: Boolean = false): ImageVector {
    val left = if (onForest) BrandPalette.Ivory else MaterialTheme.colorScheme.primary
    return remember(left) {
        ImageVector.Builder(
            name = "PassmotLogo",
            defaultWidth = 34.dp,
            defaultHeight = 27.dp,
            viewportWidth = 272f,
            viewportHeight = 216f,
        ).apply {
            addPath(pathData = addPathNodes(LEFT_BUBBLE), fill = SolidColor(left))
            addPath(pathData = addPathNodes(RIGHT_BUBBLE), fill = SolidColor(BrandPalette.Apricot))
        }.build()
    }
}
