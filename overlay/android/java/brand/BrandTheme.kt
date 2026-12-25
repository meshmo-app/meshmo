package com.bitchat.android.brand

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.ui.theme.BitchatPalette
import com.bitchat.android.ui.theme.ChatVisualTokens
import com.bitchat.android.ui.theme.PeerColorStyle
import java.text.SimpleDateFormat

// Forest and apricot palette. Only colors change; upstream layout is kept
// to keep the overlay small.

/**
 * The fixed colors of the palette, one value per name. They do not follow the theme:
 * [BrandColors] and the color schemes below choose among them for light and dark.
 */
internal object BrandPalette {
    val Forest = Color(0xFF174B3C)
    val Mint = Color(0xFF8AC6A7)
    val Apricot = Color(0xFFF3A46B)
    val Rust = Color(0xFF9C4F1D)
    val Brick = Color(0xFFB9452F)
    val Ivory = Color(0xFFF6F3EC)
    val Ink = Color(0xFF102C23)
    val Sand = Color(0xFFEDE8DC)
    val Pale = Color(0xFFEEF3EF)
    val Stone = Color(0xFFB8B49F)
    /** Graphite background, and the cards drawn on it. */
    val Night = Color(0xFF1C1E1D)
    val NightCard = Color(0xFF2A2D2B)
    /** Secondary text, on graphite and on paper. */
    val MutedOnNight = Color(0xFFA9AEAB)
    val MutedOnPaper = Color(0xFF536357)
    /** The palest text: version number, people out of reach. */
    val FaintOnNight = Color(0xFF949A97)
    val FaintOnPaper = Color(0xFF6A6F66)
    val DangerOnNight = Color(0xFFFF8A80)
    val DangerOnPaper = Color(0xFFB3261E)
}

/** Stand-ins for the literal colors upstream screens use directly. They follow light and dark. */
object BrandColors {
    val Forest: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
    val Rust: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.tertiary
    val Muted: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val Danger: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.error
}

// Graphite: a neutral dark grey under the forest band, apricot for titles and own messages,
// mint for controls.
internal val BrandDarkColorScheme = darkColorScheme(
    primary = BrandPalette.Mint,
    onPrimary = BrandPalette.Night,
    primaryContainer = Color(0xFF2F4A3E),
    onPrimaryContainer = Color(0xFFD7F0E2),
    secondary = BrandPalette.Apricot,
    onSecondary = BrandPalette.Night,
    secondaryContainer = Color(0xFF4A3324),
    onSecondaryContainer = Color(0xFFFFDAD0),
    tertiary = BrandPalette.Apricot,
    onTertiary = BrandPalette.Night,
    background = BrandPalette.Night,
    onBackground = Color(0xFFF2F2EF),
    surface = Color(0xFF242725),
    onSurface = Color(0xFFF2F2EF),
    surfaceVariant = BrandPalette.NightCard,
    onSurfaceVariant = BrandPalette.MutedOnNight,
    outline = Color(0xFF4A4F4C),
    outlineVariant = Color(0xFF3A3E3C),
    error = BrandPalette.DangerOnNight,
    onError = BrandPalette.Night
)

internal val BrandLightColorScheme = lightColorScheme(
    primary = BrandPalette.Forest,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7E8DB),
    onPrimaryContainer = BrandPalette.Ink,
    secondary = BrandPalette.Rust,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE1D6),
    onSecondaryContainer = Color(0xFF4A1500),
    tertiary = BrandPalette.Rust,
    onTertiary = Color.White,
    background = BrandPalette.Ivory,
    onBackground = Color(0xFF17382D),
    surface = Color(0xFFEDEAE2),
    onSurface = Color(0xFF17382D),
    surfaceVariant = Color(0xFFE4E6DA),
    onSurfaceVariant = BrandPalette.MutedOnPaper,
    outline = Color(0xFFC2CEC1),
    outlineVariant = Color(0xFFD8DDD0),
    error = BrandPalette.DangerOnPaper,
    onError = Color.White
)

internal val BrandDarkPalette = BitchatPalette(
    inputOutline = Color(0xFF3A3E3C),
    inputOutlineFocused = Color(0xFF5E6461),
    inputSurface = Color(0xFF242725),
    inputSurfaceFocused = BrandPalette.NightCard,
    inputButton = Color(0xFF333735),
    textTertiary = BrandPalette.FaintOnNight,
    accentOrange = BrandPalette.Apricot,
    accentPurple = BrandPalette.MutedOnNight,
    peerColors = PeerColorStyle.Dark,
)

internal val BrandLightPalette = BitchatPalette(
    inputOutline = Color(0xFFC2CEC1),
    inputOutlineFocused = Color(0xFF799780),
    inputSurface = Color(0xFFFFFFFF),
    inputSurfaceFocused = Color(0xFFF0EEE5),
    inputButton = Color(0xFFE4E6DA),
    textTertiary = BrandPalette.FaintOnPaper,
    accentOrange = BrandPalette.Rust,
    accentPurple = BrandPalette.MutedOnPaper,
    peerColors = PeerColorStyle.Light,
)

private val NamesOnPaper = listOf(
    BrandPalette.Forest, BrandPalette.Rust, Color(0xFF2F7355), BrandPalette.Brick, Color(0xFF5C6B24), Color(0xFF6E4A2A),
)
private val NamesOnNight = listOf(
    BrandPalette.Mint, BrandPalette.Apricot, Color(0xFFC3E3D0), Color(0xFFF0907A), Color(0xFFB9C98A), Color(0xFFF8D0AE),
)

/**
 * The color of a person's name in the rooms, from the hash of their identity: shades of the
 * logo's forest and apricot, as on iOS (`BrandNameColor`). Several shades, so that people stay
 * easy to tell apart. Null outside Meshmo's own palettes, where upstream's colors apply.
 */
internal fun brandNameColor(hash: ULong, palette: BitchatPalette): Color? {
    val shades = BrandShades.all.firstOrNull { it.palette == palette } ?: return null
    val names = if (shades.dark) NamesOnNight else NamesOnPaper
    return names[(hash % names.size.toULong()).toInt()]
}

/** Bubble colors: solid for own messages, plain paper for everyone else. */
internal data class BrandBubbleColors(
    val fill: Color,
    val border: Color,
    val text: Color,
    val link: Color,
    val meta: Color,
)

internal fun brandBubbleColors(isSelf: Boolean, scheme: ColorScheme): BrandBubbleColors {
    val shades = BrandShades.of(scheme)
    if (isSelf) {
        val text = shades.reading(shades.onMineDark).text
        return BrandBubbleColors(shades.mine, shades.mine, text, text, text.copy(alpha = 0.8f))
    }
    val inside = shades.reading(shades.onTheirsDark).scheme
    return BrandBubbleColors(shades.theirs, shades.theirsBorder, inside.onSurface, inside.secondary, inside.onSurfaceVariant)
}

/** An information line of a conversation ("You blocked Léa"), then its time in the paler grey. */
internal fun brandNoticeText(message: BitchatMessage, scheme: ColorScheme, timeFormatter: SimpleDateFormat): AnnotatedString {
    val shades = BrandShades.of(scheme)
    return buildAnnotatedString {
        withStyle(SpanStyle(color = shades.muted)) { append(message.content) }
        withStyle(SpanStyle(color = shades.faint, fontSize = ChatVisualTokens.SystemTimeFontSize, fontWeight = FontWeight.Normal)) {
            append("  ${timeFormatter.format(message.timestamp)}")
        }
    }
}

/** True under the dark half of the chosen colors. */
@Composable
@ReadOnlyComposable
internal fun brandIsDark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f
