package com.bitchat.android.brand

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

// Mast, head and two waves (viewBox 24 x 24, stroked).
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

// 2 phones joined by a short bar (viewBox 24 x 24, stroked).
private const val ICON_PHONES = "M4.5 5h3.5a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-3.5a2 2 0 0 1 -2 -2v-10a2 2 0 0 1 2 -2z" +
    "M16 5h3.5a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-3.5a2 2 0 0 1 -2 -2v-10a2 2 0 0 1 2 -2z"
private const val ICON_PHONES_BAR = "M10 12h4"
private const val ICON_CROSSED = "M3 3L21 21"

/**
 * What goes from phone to phone, over Bluetooth. Used in place of the Bluetooth logo, a trademark
 * licensed to members of the Bluetooth SIG. Tint it at the call site.
 */
internal val BrandPhonesIcon: ImageVector by lazy { phones("BrandPhones", ICON_PHONES, ICON_PHONES_BAR) }

/** The same phones crossed out: Bluetooth is off. */
internal val BrandPhonesOffIcon: ImageVector by lazy { phones("BrandPhonesOff", ICON_PHONES, ICON_CROSSED) }

private fun phones(name: String, vararg paths: String): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    paths.forEach { path ->
        addPath(
            pathData = addPathNodes(path),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
}.build()
