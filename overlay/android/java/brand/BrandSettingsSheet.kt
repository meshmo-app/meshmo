package com.bitchat.android.brand

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.ui.draw.rotate
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.BitchatBottomSheet
import com.bitchat.android.features.voice.LiveVoicePreferences
import com.bitchat.android.hotspot.HotspotActivity
import com.bitchat.android.net.ArtiTorManager
import com.bitchat.android.net.TorMode
import com.bitchat.android.net.TorPreferenceManager
import com.bitchat.android.nostr.NostrProofOfWork
import com.bitchat.android.nostr.PoWPreferenceManager
import com.bitchat.android.service.MeshForegroundService
import com.bitchat.android.service.MeshServicePreferences
import com.bitchat.android.spam.SpamFilterPreferences
import com.bitchat.android.ui.ApkDownloadViewModel
import com.bitchat.android.ui.ApkPreparationStatus
import com.bitchat.android.ui.ApkUiEffect
import com.bitchat.android.ui.ApkUiEvent
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.LanguagePreferenceManager
import com.bitchat.android.ui.theme.ThemePreference
import com.bitchat.android.ui.theme.ThemePreferenceManager

private val SettingsBand = Color(0xFF174B3C)
// The colors and building blocks marked internal are shared with the antenna screens.
// Accents switch to their graphite counterparts in dark mode (mockup G).
internal val SettingsForest: Color @Composable @ReadOnlyComposable get() = if (brandIsDark()) Color(0xFF8AC6A7) else SettingsBand
internal val SettingsNight = Color(0xFF1C1E1D)
internal val SettingsNightCard = Color(0xFF2A2D2B)
internal val SettingsIvory = Color(0xFFF6F3EC)
internal val SettingsInk = Color(0xFF102C23)
internal val SettingsRust: Color @Composable @ReadOnlyComposable get() = if (brandIsDark()) Color(0xFFF3A46B) else Color(0xFF9C4F1D)
internal val SettingsMuted: Color @Composable @ReadOnlyComposable get() = if (brandIsDark()) Color(0xFFA9AEAB) else Color(0xFF536357)
private val SettingsFaint: Color @Composable @ReadOnlyComposable get() = if (brandIsDark()) Color(0xFF7F8582) else Color(0xFF8A8F86)
internal val SettingsDanger: Color @Composable @ReadOnlyComposable get() = if (brandIsDark()) Color(0xFFFF8A80) else Color(0xFFB3261E)
internal val SettingsLine: Color @Composable @ReadOnlyComposable get() = if (brandIsDark()) Color.White.copy(alpha = 0.1f) else SettingsBand.copy(alpha = 0.1f)

private enum class SettingsPage { Main, Advanced, Blocked }

/**
 * Passmot's settings, replacing bitchat's About sheet. The preferences are bitchat's own (same
 * managers, same calls as `AboutSheet`); only their presentation changes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandSettingsSheet(
    viewModel: ChatViewModel,
    onDismiss: () -> Unit,
    onShowDebug: () -> Unit,
) {
    var page by remember { mutableStateOf(SettingsPage.Main) }
    var showAntenna by remember { mutableStateOf(false) }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    val density = LocalDensity.current
    var bandHeight by remember { mutableStateOf(0.dp) }
    val snackbar = remember { SnackbarHostState() }
    val sheetScope = rememberCoroutineScope()

    BitchatBottomSheet(onDismissRequest = onDismiss) {
        BackHandler(enabled = page != SettingsPage.Main) { page = SettingsPage.Main }
        Box(Modifier.fillMaxWidth()
            .brandEdgeSwipeBack(enabled = page != SettingsPage.Main) { page = SettingsPage.Main }
            .background(if (dark) SettingsNight else SettingsIvory)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(remember(page) { ScrollState(0) })
                    .padding(top = bandHeight, bottom = 32.dp),
            ) {
                when (page) {
                    SettingsPage.Main -> MainSettings(viewModel, dark, onDismiss, onOpen = { page = it }, onOpenAntenna = { showAntenna = true })
                    SettingsPage.Advanced -> AdvancedSettings(dark, onShowDebug)
                    SettingsPage.Blocked -> BlockedPeopleSettings(viewModel, dark, snackbar, sheetScope)
                }
            }
            // The band stays put; pages scroll under its torn edge.
            Box(Modifier.onSizeChanged { bandHeight = with(density) { it.height.toDp() } }) {
                when (page) {
                    SettingsPage.Main -> SettingsBand(stringResource(R.string.brand_settings_title), dark, onClose = onDismiss)
                    SettingsPage.Advanced -> SettingsBand(stringResource(R.string.brand_settings_advanced), dark, onBack = { page = SettingsPage.Main })
                    SettingsPage.Blocked -> SettingsBand(stringResource(R.string.brand_blocked_title), dark, onBack = { page = SettingsPage.Main })
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
        }
    }
    if (showAntenna) BrandAntennaSheet(viewModel, onDismiss = { showAntenna = false })
}

@Composable
private fun MainSettings(
    viewModel: ChatViewModel,
    dark: Boolean,
    onDismiss: () -> Unit,
    onOpen: (SettingsPage) -> Unit,
    onOpenAntenna: () -> Unit,
) {
    val context = LocalContext.current
    val themePref by ThemePreferenceManager.themeFlow.collectAsState()
    val spamFilterEnabled by SpamFilterPreferences.enabled.collectAsState()
    var backgroundEnabled by remember { mutableStateOf(MeshServicePreferences.isBackgroundEnabled(true)) }
    var liveVoiceEnabled by remember { mutableStateOf(LiveVoicePreferences.isEnabled(context)) }
    val torProvider = remember { ArtiTorManager.getInstance() }
    val torAvailable = remember { torProvider.isTorAvailable() }
    val torStatus by torProvider.statusFlow.collectAsState()
    var torMode by remember { mutableStateOf(TorPreferenceManager.get(context)) }

    SettingsSection(stringResource(R.string.brand_settings_me), dark) {
        BrandNameSetting(viewModel)
    }

    SettingsSection(stringResource(R.string.brand_settings_appearance), dark) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsTitle(stringResource(R.string.brand_settings_theme), dark)
            Segmented(
                options = listOf(
                    stringResource(R.string.brand_settings_theme_system) to themePref.isSystem,
                    stringResource(R.string.brand_settings_theme_light) to themePref.isLight,
                    stringResource(R.string.brand_settings_theme_dark) to themePref.isDark,
                ),
                dark = dark,
                onSelect = { index ->
                    val choice = listOf(ThemePreference.System, ThemePreference.Light, ThemePreference.Dark)[index]
                    ThemePreferenceManager.set(context, choice)
                },
            )
        }
        SettingsDivider()
        LanguageRow(dark)
    }

    SettingsSection(stringResource(R.string.brand_settings_messages), dark) {
        SettingsToggle(
            title = stringResource(R.string.brand_settings_live_voice),
            hint = stringResource(R.string.brand_settings_live_voice_hint),
            checked = liveVoiceEnabled,
            dark = dark,
            onCheckedChange = {
                liveVoiceEnabled = it
                LiveVoicePreferences.setEnabled(context, it)
            },
        )
        SettingsDivider()
        BlockedPeopleRow(viewModel, dark, onClick = { onOpen(SettingsPage.Blocked) })
    }

    SettingsSection(stringResource(R.string.brand_settings_network), dark) {
        SettingsLink(
            title = stringResource(R.string.brand_antenna_title),
            hint = stringResource(R.string.brand_antenna_settings_hint),
            dark = dark,
            onClick = onOpenAntenna,
        )
        SettingsDivider()
        SettingsToggle(
            title = stringResource(R.string.brand_settings_tor),
            hint = stringResource(R.string.brand_settings_tor_hint),
            checked = torMode == TorMode.ON,
            enabled = torAvailable,
            dark = dark,
            status = if (torMode == TorMode.ON) {
                when {
                    torStatus.running && torStatus.bootstrapPercent >= 100 -> SettingsForest
                    torStatus.running -> Color(0xFFF3A46B)
                    else -> SettingsDanger
                }
            } else null,
            onCheckedChange = { enabled ->
                torMode = if (enabled) TorMode.ON else TorMode.OFF
                TorPreferenceManager.set(context, torMode)
            },
        ) {
            when {
                !torAvailable -> SettingsNote(stringResource(R.string.brand_rooms_sheet_tor_unavailable))
                torMode != TorMode.ON -> SettingsNote(stringResource(R.string.brand_settings_tor_off), color = SettingsDanger)
            }
        }
        SettingsDivider()
        SettingsToggle(
            title = stringResource(R.string.brand_settings_background),
            hint = stringResource(R.string.brand_settings_background_hint),
            checked = backgroundEnabled,
            dark = dark,
            onCheckedChange = { enabled ->
                backgroundEnabled = enabled
                MeshServicePreferences.setBackgroundEnabled(enabled)
                if (enabled) MeshForegroundService.start(context) else MeshForegroundService.stop(context)
            },
        )
        SettingsDivider()
        SettingsToggle(
            title = stringResource(R.string.brand_settings_spam),
            hint = stringResource(R.string.brand_settings_spam_hint),
            checked = spamFilterEnabled,
            dark = dark,
            onCheckedChange = { SpamFilterPreferences.setEnabled(it) },
        )
        SettingsDivider()
        SettingsLink(
            title = stringResource(R.string.brand_settings_advanced),
            hint = stringResource(R.string.brand_settings_advanced_hint),
            dark = dark,
            onClick = { onOpen(SettingsPage.Advanced) },
        )
    }

    ShareAppSection(dark)

    HelpSection(dark)

    Spacer(Modifier.height(8.dp))
    BrandWipeSetting(viewModel, onWiped = onDismiss)

    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    Text(
        text = stringResource(R.string.brand_settings_version, version),
        fontSize = 12.sp,
        color = SettingsFaint,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    )
}

@Composable
private fun LanguageRow(dark: Boolean) {
    val context = LocalContext.current
    val languages = remember(context) { LanguagePreferenceManager.supportedLanguages(context) }
    var selectedTag by remember { mutableStateOf(LanguagePreferenceManager.currentLanguageTag()) }
    var open by remember { mutableStateOf(false) }
    val systemLabel = stringResource(R.string.brand_settings_language_system)
    val choose: (String) -> Unit = { tag ->
        open = false
        if (tag != selectedTag) {
            selectedTag = tag
            LanguagePreferenceManager.setLanguage(tag)
        }
    }

    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { open = true }
                .padding(14.dp),
        ) {
            Box(Modifier.weight(1f)) { SettingsTitle(stringResource(R.string.brand_settings_language), dark) }
            Text(
                text = languages.firstOrNull { it.languageTag == selectedTag }?.endonym ?: systemLabel,
                fontSize = 15.sp,
                color = SettingsMuted,
            )
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = SettingsMuted, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            LanguageItem(systemLabel, selectedTag.isEmpty()) { choose("") }
            languages.forEach { language ->
                LanguageItem(language.endonym, selectedTag == language.languageTag) { choose(language.languageTag) }
            }
        }
    }
}

@Composable
private fun LanguageItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        trailingIcon = if (selected) {
            { Icon(Icons.Filled.Check, contentDescription = null, tint = SettingsForest) }
        } else null,
        onClick = onClick,
        modifier = Modifier.semantics { this.selected = selected },
    )
}

/** Hands the installed app over Wi-Fi or Quick Share, through bitchat's own share flow. */
@Composable
private fun ShareAppSection(dark: Boolean) {
    val context = LocalContext.current
    val apkViewModel: ApkDownloadViewModel = viewModel()
    val apkUiState by apkViewModel.state.collectAsStateWithLifecycle()
    val chooserTitle = stringResource(R.string.brand_settings_share_chooser)
    val shareable = when (val status = apkUiState.apkStatus) {
        is ApkPreparationStatus.Ready -> status
        is ApkPreparationStatus.Downloading -> status.shareableFallback
        else -> null
    }

    LaunchedEffect(Unit) {
        apkViewModel.onEvent(ApkUiEvent.CheckStatus)
        apkViewModel.effect.collect { effect ->
            when (effect) {
                is ApkUiEffect.NavigateToHotspot -> {
                    val intent = Intent(context, HotspotActivity::class.java)
                    intent.putExtra(HotspotActivity.EXTRA_APK_PATH, effect.apkPath)
                    context.startActivity(intent)
                }
                is ApkUiEffect.ShareApk -> {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/vnd.android.package-archive"
                        putExtra(Intent.EXTRA_STREAM, effect.apkUri)
                        clipData = android.content.ClipData.newRawUri("", effect.apkUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(intent, chooserTitle).apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(chooser)
                }
                is ApkUiEffect.ShowToast -> Toast.makeText(context, effect.message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    if (shareable == null) return
    SettingsSection(stringResource(R.string.brand_settings_passmot), dark) {
        SettingsLink(
            title = stringResource(R.string.brand_settings_share_wifi),
            hint = stringResource(R.string.brand_settings_share_wifi_hint),
            dark = dark,
            onClick = { apkViewModel.onEvent(ApkUiEvent.HotspotShareClicked) },
        )
        SettingsDivider()
        SettingsLink(
            title = stringResource(R.string.brand_settings_share_other),
            hint = stringResource(R.string.brand_settings_share_other_hint),
            dark = dark,
            onClick = { apkViewModel.onEvent(ApkUiEvent.AppShareClicked) },
        )
    }

    if (apkUiState.showShareApkDialog) {
        AlertDialog(
            onDismissRequest = { apkViewModel.onEvent(ApkUiEvent.DismissShareDialog) },
            title = { Text(stringResource(R.string.brand_settings_share_title)) },
            text = { Text(stringResource(R.string.brand_settings_share_body)) },
            confirmButton = {
                TextButton(onClick = { apkViewModel.onEvent(ApkUiEvent.ConfirmAppShare) }) {
                    Text(stringResource(R.string.brand_settings_share_confirm), color = SettingsForest, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { apkViewModel.onEvent(ApkUiEvent.DismissShareDialog) }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

/** Proof of work, Tor's state and the debug tools: what bitchat shows up front. */
@Composable
private fun AdvancedSettings(dark: Boolean, onShowDebug: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { PoWPreferenceManager.init(context) }
    val powEnabled by PoWPreferenceManager.powEnabled.collectAsState()
    val powDifficulty by PoWPreferenceManager.powDifficulty.collectAsState()
    val torProvider = remember { ArtiTorManager.getInstance() }
    val torStatus by torProvider.statusFlow.collectAsState()

    SettingsSection(stringResource(R.string.brand_settings_pow_section), dark) {
        SettingsToggle(
            title = stringResource(R.string.brand_settings_pow),
            hint = stringResource(R.string.brand_settings_pow_hint),
            checked = powEnabled,
            dark = dark,
            onCheckedChange = { PoWPreferenceManager.setPowEnabled(it) },
        )
        if (powEnabled) {
            SettingsDivider()
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SettingsTitle(stringResource(R.string.brand_settings_pow_level), dark) }
                    Text(
                        text = stringResource(
                            R.string.brand_settings_pow_value,
                            powDifficulty,
                            NostrProofOfWork.estimateMiningTime(powDifficulty),
                        ),
                        fontSize = 13.sp,
                        color = SettingsMuted,
                    )
                }
                Slider(
                    value = powDifficulty.toFloat(),
                    onValueChange = { PoWPreferenceManager.setPowDifficulty(it.toInt()) },
                    valueRange = 0f..32f,
                    steps = 31,
                    colors = SliderDefaults.colors(
                        thumbColor = SettingsForest,
                        activeTrackColor = SettingsForest,
                        inactiveTrackColor = SettingsLine,
                    ),
                )
            }
        }
    }

    if (TorPreferenceManager.get(context) == TorMode.ON) {
        SettingsSection(stringResource(R.string.brand_settings_tor), dark) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SettingsTitle(
                    if (torStatus.running) {
                        stringResource(R.string.brand_settings_tor_connected, torStatus.bootstrapPercent)
                    } else {
                        stringResource(R.string.brand_settings_tor_disconnected)
                    },
                    dark,
                )
                if (torStatus.lastLogLine.isNotEmpty()) {
                    SettingsNote(torStatus.lastLogLine.take(120))
                }
            }
        }
    }

    SettingsSection(stringResource(R.string.brand_settings_diagnostics), dark) {
        SettingsLink(
            title = stringResource(R.string.brand_settings_debug),
            hint = stringResource(R.string.brand_settings_debug_hint),
            dark = dark,
            onClick = onShowDebug,
        )
    }
}

/**
 * The info page behind the "i" on home: the journey of a message in six cards, the questions
 * people ask, then the symbols Passmot's screens show.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandInfosSheet(onDismiss: () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val density = LocalDensity.current
    var bandHeight by remember { mutableStateOf(0.dp) }
    val text = if (dark) SettingsIvory else SettingsInk
    val cardColor = if (dark) SettingsNightCard else Color.White
    val pager = rememberPagerState(pageCount = { InfoCards.size })
    var openQuestion by remember { mutableStateOf<Int?>(null) }

    BitchatBottomSheet(onDismissRequest = onDismiss) {
        Box(Modifier.fillMaxWidth().background(if (dark) SettingsNight else SettingsIvory)) {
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
                            .height(350.dp)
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

                // Only the symbols Passmot's own screens show.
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
private fun InfoLabel(text: String, top: androidx.compose.ui.unit.Dp = 4.dp) {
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
    val color = if (yes) SettingsForest else Color(0xFFB9452F)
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

// Building blocks

@Composable
internal fun SettingsBand(title: String, dark: Boolean, onClose: (() -> Unit)? = null, onBack: (() -> Unit)? = null) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(SettingsBand)
                .padding(start = if (onBack != null) 8.dp else 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.brand_settings_back), tint = SettingsIvory)
                }
            }
            Text(
                text = title,
                color = SettingsIvory,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.clip(CircleShape).background(SettingsIvory.copy(alpha = 0.14f)),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.brand_settings_close), tint = SettingsIvory)
                }
            }
        }
        PaperEdge(dark)
    }
}

@Composable
internal fun SettingsSection(title: String, dark: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Text(
        text = title.uppercase(),
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.5.sp,
        color = SettingsMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp).semantics { heading() },
    )
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (dark) SettingsNightCard else Color.White)
            .border(BorderStroke(1.dp, SettingsLine), RoundedCornerShape(16.dp)),
        content = content,
    )
}

@Composable
internal fun SettingsDivider() {
    Box(Modifier.padding(start = 14.dp).fillMaxWidth().height(1.dp).background(SettingsLine))
}

@Composable
internal fun SettingsTitle(text: String, dark: Boolean) {
    Text(text = text, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (dark) SettingsIvory else SettingsInk)
}

@Composable
internal fun SettingsNote(text: String, color: Color = SettingsMuted) {
    Text(text = text, fontSize = 13.sp, lineHeight = 17.sp, color = color)
}

@Composable
private fun SettingsToggle(
    title: String,
    hint: String,
    checked: Boolean,
    dark: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    status: Color? = null,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsTitle(title, dark)
                    if (status != null) {
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.size(8.dp).clip(CircleShape).background(status))
                    }
                }
                SettingsNote(hint)
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = SettingsForest,
                    checkedBorderColor = SettingsForest,
                ),
            )
        }
        extra()
    }
}

/** Help and abuse reports, contact and terms, on Passmot's website in the phone's language. */
@Composable
private fun HelpSection(dark: Boolean) {
    val uriHandler = LocalUriHandler.current
    val french = java.util.Locale.getDefault().language == "fr"
    val site = "https://meshmo.app"
    SettingsSection(stringResource(R.string.brand_settings_help_section), dark) {
        SettingsLink(
            title = stringResource(R.string.brand_settings_help),
            hint = stringResource(R.string.brand_settings_help_hint),
            dark = dark,
            onClick = { runCatching { uriHandler.openUri(site + if (french) "/aide/" else "/en/help/") } },
        )
        SettingsDivider()
        SettingsLink(
            title = stringResource(R.string.brand_settings_contact),
            hint = stringResource(R.string.brand_settings_contact_hint),
            dark = dark,
            onClick = { runCatching { uriHandler.openUri("mailto:contact@meshmo.app") } },
        )
        SettingsDivider()
        SettingsLink(
            title = stringResource(R.string.brand_settings_terms),
            hint = stringResource(R.string.brand_settings_terms_hint),
            dark = dark,
            onClick = { runCatching { uriHandler.openUri(site + if (french) "/conditions/" else "/en/terms/") } },
        )
    }
}

@Composable
internal fun SettingsLink(title: String, hint: String, dark: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SettingsTitle(title, dark)
            SettingsNote(hint)
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = SettingsMuted, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun Segmented(options: List<Pair<String, Boolean>>, dark: Boolean, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (dark) Color.White.copy(alpha = 0.08f) else Color(0xFFEDE8DC))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, (label, selected) ->
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = if (selected && dark) SettingsNight else if (selected || dark) SettingsIvory else SettingsInk,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (selected) SettingsForest else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(vertical = 8.dp),
            )
        }
    }
}
