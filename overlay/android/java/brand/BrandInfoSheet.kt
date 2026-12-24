package com.bitchat.android.brand

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.BitchatBottomSheet

/**
 * The info page behind the "i" on home: the journey of a message in seven cards, the questions
 * people ask, then the symbols Meshmo's screens show.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandInfosSheet(onDismiss: () -> Unit) {
    val dark = brandIsDark()
    val density = LocalDensity.current
    var bandHeight by remember { mutableStateOf(0.dp) }
    val text = if (dark) BrandPalette.Ivory else BrandPalette.Ink
    val cardColor = if (dark) BrandPalette.NightCard else Color.White
    val pager = rememberPagerState(pageCount = { InfoCards.size })
    var openQuestion by remember { mutableStateOf<Int?>(null) }

    BitchatBottomSheet(onDismissRequest = onDismiss) {
        Box(Modifier.fillMaxWidth().background(if (dark) BrandPalette.Night else BrandPalette.Ivory)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(remember { ScrollState(0) })
                    .padding(top = bandHeight, bottom = 32.dp),
            ) {
                InfoLabel(stringResource(R.string.brand_info_journey))
                HorizontalPager(
                    state = pager,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    pageSpacing = 10.dp,
                ) { index ->
                    val card = InfoCards[index]
                    Column(
                        Modifier
                            .fillMaxWidth()
                            // Grows with the text size and on a wide screen, where the drawing is taller.
                            .heightIn(min = 350.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(cardColor)
                            .border(BorderStroke(1.dp, SettingsLine), RoundedCornerShape(20.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BrandInfoDrawing(card.drawing)
                        Text(
                            text = stringResource(R.string.brand_info_step, index + 1, InfoCards.size).uppercase(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp,
                            color = SettingsRust,
                        )
                        Text(stringResource(card.title), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 23.sp, color = text)
                        Text(stringResource(card.body), fontSize = 14.sp, lineHeight = 19.sp, color = SettingsMuted)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    repeat(InfoCards.size) { index ->
                        val selected = index == pager.currentPage
                        Box(
                            Modifier
                                .size(width = if (selected) 22.dp else 8.dp, height = 8.dp)
                                .clip(CircleShape)
                                .background(if (selected) SettingsForest else Color(0xFFD4D1C6)),
                        )
                    }
                }

                InfoLabel(stringResource(R.string.brand_info_questions), top = 18.dp)
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    InfoQuestions.forEachIndexed { index, item ->
                        val isOpen = openQuestion == index
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardColor)
                                .border(BorderStroke(1.dp, SettingsLine), RoundedCornerShape(18.dp))
                                .clickable { openQuestion = if (isOpen) null else index }
                                .animateContentSize()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.Top) {
                                Text(
                                    stringResource(item.question),
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = text,
                                    modifier = Modifier.weight(1f),
                                )
                                val stamp = item.stamp
                                if (isOpen && stamp != null) {
                                    Stamp(stamp)
                                } else {
                                    Icon(
                                        Icons.Filled.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = SettingsRust,
                                        modifier = Modifier.rotate(if (isOpen) 180f else 0f),
                                    )
                                }
                            }
                            if (isOpen) {
                                item.drawing?.let { BrandInfoDrawing(it) }
                                Text(stringResource(item.answer), fontSize = 14.sp, lineHeight = 19.sp, color = SettingsMuted)
                            }
                        }
                    }
                }

                // Only the symbols Meshmo's own screens show.
                val symbols = listOf(
                    Icons.Filled.Bluetooth to R.string.brand_info_symbol_mesh,
                    Icons.Outlined.Public to R.string.brand_info_symbol_internet,
                    Icons.Filled.Lock to R.string.brand_info_symbol_encrypted,
                    Icons.Filled.Star to R.string.brand_info_symbol_favorite,
                    Icons.Filled.PushPin to R.string.brand_info_symbol_pinned,
                    Icons.Outlined.NotificationsOff to R.string.brand_info_symbol_muted,
                )
                SettingsSection(stringResource(R.string.brand_info_symbols), dark) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        symbols.chunked(2).forEach { pair ->
                            Row {
                                pair.forEach { (icon, label) ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f).padding(vertical = 5.dp),
                                    ) {
                                        Icon(icon, contentDescription = null, tint = SettingsForest, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(10.dp))
                                        Text(stringResource(label), fontSize = 13.sp, color = text)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Box(Modifier.onSizeChanged { bandHeight = with(density) { it.height.toDp() } }) {
                SettingsBand(stringResource(R.string.brand_info_title), dark, onClose = onDismiss)
            }
        }
    }
}

private class InfoCard(val drawing: InfoDrawing, val title: Int, val body: Int)

private val InfoCards = listOf(
    InfoCard(InfoDrawing.Bluetooth, R.string.brand_info_card1, R.string.brand_info_card1_body),
    InfoCard(InfoDrawing.Relays, R.string.brand_info_card2, R.string.brand_info_card2_body),
    InfoCard(InfoDrawing.Sealed, R.string.brand_info_card3, R.string.brand_info_card3_body),
    InfoCard(InfoDrawing.Antenna, R.string.brand_info_card_antenna, R.string.brand_info_card_antenna_body),
    InfoCard(InfoDrawing.Zones, R.string.brand_info_card4, R.string.brand_info_card4_body),
    InfoCard(InfoDrawing.Favorites, R.string.brand_info_card5, R.string.brand_info_card5_body),
    InfoCard(InfoDrawing.Wipe, R.string.brand_info_card6, R.string.brand_info_card6_body),
)

/** Each answer may carry a yes/no stamp and one of the card drawings. */
private class InfoQuestion(val question: Int, val answer: Int, val stamp: Boolean?, val drawing: InfoDrawing?)

private val InfoQuestions = listOf(
    InfoQuestion(R.string.brand_info_q1, R.string.brand_info_a1, false, InfoDrawing.Bluetooth),
    InfoQuestion(R.string.brand_info_q2, R.string.brand_info_a2, false, InfoDrawing.Sealed),
    InfoQuestion(R.string.brand_info_q3, R.string.brand_info_a3, false, null),
    InfoQuestion(R.string.brand_info_q4, R.string.brand_info_a4, null, InfoDrawing.Relays),
    InfoQuestion(R.string.brand_info_q5, R.string.brand_info_a5, null, InfoDrawing.Wipe),
    InfoQuestion(R.string.brand_info_q6, R.string.brand_info_a6, true, null),
)

@Composable
private fun InfoLabel(text: String, top: Dp = 4.dp) {
    Text(
        text = text.uppercase(),
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.5.sp,
        color = SettingsMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = top, bottom = 8.dp).semantics { heading() },
    )
}

/** A rubber stamp, as on a letter: OUI in forest, NON in brick. */
@Composable
private fun Stamp(yes: Boolean) {
    val color = if (yes) SettingsForest else BrandPalette.Brick
    Text(
        text = stringResource(if (yes) R.string.brand_info_yes else R.string.brand_info_no),
        fontSize = 17.sp,
        fontWeight = FontWeight.Black,
        letterSpacing = 1.sp,
        color = color,
        modifier = Modifier
            .rotate(-10f)
            .border(BorderStroke(3.dp, color), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 1.dp),
    )
}
