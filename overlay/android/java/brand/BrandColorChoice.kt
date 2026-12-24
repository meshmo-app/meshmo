package com.bitchat.android.brand

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.View
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.ui.isFromSelf
import com.bitchat.android.ui.media.MediaBubbleShell
import com.bitchat.android.ui.theme.BitchatPalette
import com.bitchat.android.ui.theme.LocalBitchatPalette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat

/**
 * The colors a person can pick in the settings, the same as on iOS (`BrandColorChoice`). Each
 * choice has a light and a dark set, so it follows the theme chosen above it. The forest band
 * and its torn edge never change.
 */
enum class BrandColorChoice(@StringRes internal val title: Int) {
    MESHMO(R.string.brand_settings_colors_meshmo),
    KRAFT(R.string.brand_settings_colors_kraft),
    FOREST(R.string.brand_settings_colors_forest),
    BLUE(R.string.brand_settings_colors_blue);

    internal fun shades(dark: Boolean): BrandShades = when (this) {
        MESHMO -> if (dark) BrandShades.Graphite else BrandShades.Ivory
        KRAFT -> if (dark) BrandShades.KraftDark else BrandShades.KraftLight
        FOREST -> if (dark) BrandShades.ForestDark else BrandShades.ForestLight
        BLUE -> if (dark) BrandShades.BlueDark else BrandShades.BlueLight
    }
}

/** Where the choice is kept, beside upstream's theme preference. Read once, on first use. */
internal object BrandColorPreference {
    private const val PREFS_NAME = "bitchat_settings"
    private const val KEY = "brand_colors"
    private var state: MutableStateFlow<BrandColorChoice>? = null

    fun flow(context: Context): StateFlow<BrandColorChoice> = mutable(context)

    fun set(context: Context, choice: BrandColorChoice) {
        prefs(context).edit().putString(KEY, choice.name).apply()
        mutable(context).value = choice
    }

    @Synchronized
    private fun mutable(context: Context): MutableStateFlow<BrandColorChoice> = state
        ?: MutableStateFlow(named(prefs(context).getString(KEY, null))).also { state = it }

    /** The default look for a name this version does not know. */
    fun named(name: String?): BrandColorChoice =
        BrandColorChoice.entries.firstOrNull { it.name == name } ?: BrandColorChoice.MESHMO

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}

/**
 * What a set of colors decides, beside the Material [scheme] and upstream's [palette] made from
 * the same colors. The colors that stay the same in every choice are in [BrandPalette].
 */
internal class BrandShades private constructor(
    val dark: Boolean,
    val card: Color,
    val text: Color,
    val title: Color,
    val line: Color,
    val field: Color,
    val pale: Color,
    val faint: Color,
    /** Tells a Bluetooth room from an Internet or antenna one, which take the tertiary color. */
    val network: Color,
    val theirs: Color,
    val theirsBorder: Color,
    val mine: Color,
    /** Which half of the colors reads on each bubble, whatever the mode around it. */
    val onTheirsDark: Boolean,
    val onMineDark: Boolean,
    /** The forest notes are drawn paler, or they vanish into a page almost as dark or as green. */
    val paleNotes: Boolean,
    val scheme: ColorScheme,
    val palette: BitchatPalette,
) {
    val page: Color get() = scheme.background
    val accent: Color get() = scheme.primary
    val rust: Color get() = scheme.tertiary
    val muted: Color get() = scheme.onSurfaceVariant

    /** The set of the same choice to read on a bubble, light or dark. */
    fun reading(onDark: Boolean): BrandShades =
        if (onDark == dark) this else BrandColorChoice.entries.first { it.shades(dark) === this }.shades(onDark)

    companion object {
        private val ForestBubble = Color(0xFF1F5A48)

        val Ivory = BrandShades(
            dark = false, card = Color.White, text = BrandPalette.Ink, title = BrandPalette.Forest,
            line = BrandPalette.Forest.copy(alpha = 0.1f), field = BrandPalette.Sand, pale = BrandPalette.Pale,
            faint = BrandPalette.FaintOnPaper, network = BrandPalette.Forest,
            theirs = Color.White, theirsBorder = Color(0xFFE4E6DA), mine = BrandPalette.Apricot,
            onTheirsDark = false, onMineDark = false, paleNotes = false,
            scheme = BrandLightColorScheme, palette = BrandLightPalette,
        )
        val Graphite = BrandShades(
            dark = true, card = BrandPalette.NightCard, text = BrandPalette.Ivory, title = BrandPalette.Apricot,
            line = Color.White.copy(alpha = 0.1f), field = Color.White.copy(alpha = 0.1f), pale = BrandPalette.NightCard,
            faint = BrandPalette.FaintOnNight, network = BrandPalette.Mint,
            theirs = BrandPalette.NightCard, theirsBorder = Color(0xFF3A3E3C), mine = BrandPalette.Apricot,
            onTheirsDark = true, onMineDark = false, paleNotes = true,
            scheme = BrandDarkColorScheme, palette = BrandDarkPalette,
        )
        val KraftLight = light(
            page = 0xFFEDE0C9, card = 0xFFFBF4E7, muted = 0xFF5E5443, faint = 0xFF6B5F4C, line = 0xFFD6C5A8,
            field = 0xFFE0D0B4, pale = 0xFFEFE4CF, border = 0xFFDCCBAE, mine = ForestBubble, onMineDark = true,
        )
        val KraftDark = dark(
            page = 0xFF211B15, card = 0xFF30281F, text = 0xFFF5EDDF, muted = 0xFFB8AB98, faint = 0xFF9D9083,
            line = 0xFF3B3228, field = 0xFF3A3126, theirs = 0xFF30281F, border = 0xFF43382C,
            mine = ForestBubble, onMineDark = true, paleNotes = false,
        )
        val ForestLight = light(
            page = 0xFFDDE9DF, card = 0xFFF8FBF7, muted = 0xFF47594E, faint = 0xFF566A5D, line = 0xFFC3D5C8,
            field = 0xFFD0E0D4, pale = 0xFFE4EEE7, border = 0xFFC9DACD,
        )
        val ForestDark = dark(
            page = 0xFF0E231C, card = 0xFF18362B, text = 0xFFF3EFE4, muted = 0xFFA5BBAF, faint = 0xFF8DA599,
            line = 0xFF214437, field = 0xFF214437, theirs = 0xFF1B3B30, border = 0xFF2A5042, paleNotes = true,
        )
        val BlueLight = light(
            page = 0xFFDDE5EE, card = 0xFFF9FBFD, muted = 0xFF47566A, faint = 0xFF56657A, line = 0xFFC4D0DD,
            field = 0xFFD0DBE7, pale = 0xFFE6ECF3, border = 0xFFC8D4E1,
        )
        val BlueDark = dark(
            page = 0xFF1B2430, card = 0xFF263140, text = 0xFFF3EFE6, muted = 0xFFA9B4C0, faint = 0xFF8F9BA9,
            line = 0xFF2F3B4B, field = 0xFF2F3B4B, theirs = 0xFFF3EDE0, border = 0xFFF3EDE0,
            onTheirsDark = false, paleNotes = false,
        )

        val all: List<BrandShades> = BrandColorChoice.entries.flatMap { listOf(it.shades(false), it.shades(true)) }

        /** The set [scheme] was made from: each has its own page color. */
        fun of(scheme: ColorScheme): BrandShades = all.firstOrNull { it.page == scheme.background }
            ?: if (scheme.background.luminance() < 0.5f) Graphite else Ivory

        private fun light(
            page: Long, card: Long, muted: Long, faint: Long, line: Long, field: Long, pale: Long, border: Long,
            mine: Color = BrandPalette.Apricot, onMineDark: Boolean = false,
        ) = BrandShades(
            dark = false, card = Color(card), text = BrandPalette.Ink, title = BrandPalette.Forest,
            line = Color(line), field = Color(field), pale = Color(pale), faint = Color(faint),
            network = BrandPalette.Forest,
            theirs = Color(card), theirsBorder = Color(border), mine = mine,
            onTheirsDark = false, onMineDark = onMineDark, paleNotes = false,
            scheme = BrandLightColorScheme.with(
                page = Color(page), card = Color(card), raised = Color(field), field = Color(field),
                text = BrandLightColorScheme.onSurface, muted = Color(muted), border = Color(border), line = Color(line),
            ),
            palette = BrandLightPalette.with(Color(card), Color(field), Color(muted), Color(faint), Color(border)),
        )

        private fun dark(
            page: Long, card: Long, text: Long, muted: Long, faint: Long, line: Long, field: Long,
            theirs: Long, border: Long, mine: Color = BrandPalette.Apricot,
            onTheirsDark: Boolean = true, onMineDark: Boolean = false, paleNotes: Boolean,
        ) = BrandShades(
            dark = true, card = Color(card), text = Color(text), title = Color(text),
            line = Color(line), field = Color(field), pale = Color(card), faint = Color(faint),
            network = Color(0xFF9CCFB4),
            theirs = Color(theirs), theirsBorder = Color(border), mine = mine,
            onTheirsDark = onTheirsDark, onMineDark = onMineDark, paleNotes = paleNotes,
            scheme = BrandDarkColorScheme.copy(primary = BrandPalette.Apricot, onPrimary = BrandPalette.Ink).with(
                page = Color(page), card = Color(card), raised = Color(card), field = Color(field),
                text = Color(text), muted = Color(muted), border = Color(line), line = Color(line),
            ),
            palette = BrandDarkPalette.with(Color(card), Color(field), Color(muted), Color(faint), Color(line)),
        )

        private fun ColorScheme.with(
            page: Color, card: Color, raised: Color, field: Color, text: Color, muted: Color, border: Color, line: Color,
        ) = copy(
            primaryContainer = field, onPrimaryContainer = text,
            secondaryContainer = field, onSecondaryContainer = text,
            tertiaryContainer = field, onTertiaryContainer = text,
            background = page, onBackground = text,
            surface = card, onSurface = text,
            surfaceVariant = raised, onSurfaceVariant = muted,
            surfaceContainerLowest = card, surfaceContainerLow = card, surfaceContainer = card,
            surfaceContainerHigh = card, surfaceContainerHighest = card,
            outline = border, outlineVariant = line,
        )

        private fun BitchatPalette.with(card: Color, field: Color, muted: Color, faint: Color, border: Color) = copy(
            inputOutline = border,
            inputOutlineFocused = faint,
            inputSurface = card,
            inputSurfaceFocused = card,
            inputButton = field,
            textTertiary = faint,
            accentPurple = muted,
        )
    }
}

/** The colors the screen is drawn in. */
internal val brandShades: BrandShades
    @Composable @ReadOnlyComposable get() = BrandShades.of(MaterialTheme.colorScheme)

/** The colors chosen in the settings, for upstream's theme. */
@Composable
internal fun rememberBrandShades(dark: Boolean): BrandShades {
    val context = LocalContext.current
    val choice by remember { BrandColorPreference.flow(context) }.collectAsStateWithLifecycle()
    return choice.shades(dark)
}

/**
 * The colors that read on a bubble, for all that upstream draws in it: an ivory bubble on a
 * blue night takes the light set, a forest one on kraft paper the dark set.
 */
@Composable
internal fun BrandBubbleTheme(isSelf: Boolean, content: @Composable () -> Unit) {
    val around = MaterialTheme.colorScheme
    val shades = BrandShades.of(around)
    val inside = shades.reading(if (isSelf) shades.onMineDark else shades.onTheirsDark)
    // The page color stays: it is what tells the chosen set.
    val scheme = remember(inside, around) { if (inside === shades) around else inside.scheme.copy(background = around.background) }
    CompositionLocalProvider(LocalBitchatPalette provides inside.palette) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** Upstream's extra colors to read on a bubble. */
@Composable
@ReadOnlyComposable
internal fun brandBubblePalette(isSelf: Boolean): BitchatPalette {
    val shades = brandShades
    return shades.reading(if (isSelf) shades.onMineDark else shades.onTheirsDark).palette
}

/** Upstream's [MediaBubbleShell] in the colors that read on the bubble. */
@Composable
internal fun BrandMediaBubble(
    message: BitchatMessage,
    currentUserNickname: String,
    myPeerID: String,
    showSender: Boolean,
    timeFormatter: SimpleDateFormat,
    onNicknameClick: ((String) -> Unit)?,
    onLongPress: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    BrandBubbleTheme(message.isFromSelf(currentUserNickname, myPeerID)) {
        MediaBubbleShell(
            message, currentUserNickname, myPeerID, showSender, timeFormatter, onNicknameClick, onLongPress, modifier, content,
        )
    }
}

/** True inside a header drawn on the forest band. */
internal val LocalBrandOnForest = staticCompositionLocalOf { false }

/** Whether forest notes and rounds take their paler drawing here. */
@Composable
@ReadOnlyComposable
internal fun brandPaleNotes(): Boolean {
    val shades = brandShades
    return shades.paleNotes || (shades.dark && LocalBrandOnForest.current)
}

/** The activities whose status bar lies on the forest band: its clock and icons turn light. */
internal object BrandStatusBar {
    private val bands = mutableStateMapOf<Int, Int>()

    /** Observed by the theme, which redraws the icons when the band comes or goes. */
    fun isForest(view: View): Boolean = (bands[key(view)] ?: 0) > 0

    fun change(view: View, by: Int) {
        val count = (bands[key(view)] ?: 0) + by
        if (count > 0) bands[key(view)] = count else bands.remove(key(view))
    }

    /** The activity, also from a sheet, which has a window and a context of its own. */
    private fun key(view: View): Int {
        var context = view.context
        while (context !is Activity && context is ContextWrapper) context = context.baseContext
        return System.identityHashCode(context)
    }
}

/** Placed in a screen that paints the forest band up to the top of the window. */
@Composable
internal fun BrandForestStatusBar() {
    val view = LocalView.current
    DisposableEffect(view) {
        BrandStatusBar.change(view, 1)
        onDispose { BrandStatusBar.change(view, -1) }
    }
}

/**
 * Placed in a sheet. Its window picks the shade of the clock and of the navigation buttons once,
 * when it opens: they follow the band behind it, and the theme when it changes in the settings.
 */
@Composable
internal fun BrandSheetBars() {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window ?: return
    val dark = brandIsDark()
    val forest = BrandStatusBar.isForest(view)
    SideEffect {
        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = !dark && !forest
            isAppearanceLightNavigationBars = !dark
        }
        // The sheet's own color shows under the buttons, as upstream's theme does for the screens.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
    }
}

/** Four small conversations, each in its own colors, under the light or dark choice. */
@Composable
internal fun BrandColorPicker() {
    val context = LocalContext.current
    val dark = brandIsDark()
    val current by remember { BrandColorPreference.flow(context) }.collectAsStateWithLifecycle()
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().selectableGroup(),
    ) {
        BrandColorChoice.entries.forEach { choice ->
            val selected = choice == current
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .weight(1f)
                    .selectable(selected = selected, role = Role.RadioButton) { BrandColorPreference.set(context, choice) },
            ) {
                ColorTile(choice.shades(dark), selected)
                Text(
                    text = stringResource(choice.title),
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (selected) brandShades.text else SettingsMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ColorTile(shades: BrandShades, selected: Boolean) {
    val shape = RoundedCornerShape(12.dp)
    val accent = brandShades.accent
    Box {
        Column(
            Modifier
                .fillMaxWidth()
                .height(72.dp)
                .clip(shape)
                .background(shades.page)
                .border(if (selected) 3.dp else 1.dp, if (selected) accent else brandShades.faint.copy(alpha = 0.5f), shape),
        ) {
            Box(Modifier.fillMaxWidth().height(13.dp).background(BrandPalette.Forest))
            PaperEdge(shades.dark)
            Column(
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp),
            ) {
                TileBubble(shades.theirs, shades.theirsBorder, 34.dp, Modifier.align(Alignment.Start))
                TileBubble(shades.mine, shades.mine, 30.dp, Modifier.align(Alignment.End))
            }
        }
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = brandShades.page,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 5.dp, y = 5.dp)
                    .size(18.dp)
                    .background(accent, CircleShape)
                    .padding(3.dp),
            )
        }
    }
}

@Composable
private fun TileBubble(fill: Color, border: Color, width: Dp, modifier: Modifier) {
    Box(modifier.width(width).height(11.dp).background(fill, CircleShape).border(1.dp, border, CircleShape))
}
