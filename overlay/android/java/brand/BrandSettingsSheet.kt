package com.bitchat.android.brand

import android.content.ClipData
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
import com.bitchat.android.geohash.LocationChannelManager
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

// The colors and building blocks marked internal are shared with the antenna screens.
// The colors of the chosen set, under the names the settings screens use.
internal val SettingsForest: Color @Composable @ReadOnlyComposable get() = brandShades.accent
internal val SettingsRust: Color @Composable @ReadOnlyComposable get() = brandShades.rust
internal val SettingsMuted: Color @Composable @ReadOnlyComposable get() = brandShades.muted
private val SettingsFaint: Color @Composable @ReadOnlyComposable get() = brandShades.faint
internal val SettingsDanger: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.error
internal val SettingsLine: Color @Composable @ReadOnlyComposable get() = brandShades.line

private enum class SettingsPage { Main, Advanced, Blocked }

/**
 * Meshmo's settings, replacing bitchat's About sheet. The preferences are bitchat's own (same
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
    val dark = brandIsDark()

    val density = LocalDensity.current
    var bandHeight by remember { mutableStateOf(0.dp) }
    val snackbar = remember { SnackbarHostState() }
    val sheetScope = rememberCoroutineScope()

    BitchatBottomSheet(onDismissRequest = onDismiss) {
        BackHandler(enabled = page != SettingsPage.Main) { page = SettingsPage.Main }
        Box(Modifier.fillMaxWidth()
            .brandEdgeSwipeBack(enabled = page != SettingsPage.Main) { page = SettingsPage.Main }
            .background(brandShades.page)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(remember(page) { ScrollState(0) })
                    .padding(top = bandHeight, bottom = 32.dp),
            ) {
                when (page) {
                    SettingsPage.Main -> MainSettings(viewModel, dark, onDismiss, onOpen = { page = it }, onOpenAntenna = { showAntenna = true })
                    SettingsPage.Advanced -> AdvancedSettings(onShowDebug)
                    SettingsPage.Blocked -> BlockedPeopleSettings(viewModel, snackbar, sheetScope)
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
    var notificationsHidden by remember { mutableStateOf(BrandNotificationPrivacy.isHidden(context)) }
    val readReceiptsOn by remember { BrandReadReceipts.flow(context) }.collectAsState()
    val blursPhotos = brandPhotoBlurOn()
    val tor = rememberBrandTorSwitch()
    val torStatus by remember { ArtiTorManager.getInstance() }.statusFlow.collectAsState()

    SettingsSection(stringResource(R.string.brand_settings_me)) {
        BrandNameSetting(viewModel)
    }

    SettingsSection(stringResource(R.string.brand_settings_appearance)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsTitle(stringResource(R.string.brand_settings_theme))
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
            SettingsTitle(stringResource(R.string.brand_settings_colors))
            BrandColorPicker()
        }
        SettingsDivider()
        LanguageRow()
    }

    SettingsSection(stringResource(R.string.brand_settings_messages)) {
        SettingsToggle(
            title = stringResource(R.string.brand_settings_live_voice),
            hint = stringResource(R.string.brand_settings_live_voice_hint),
            checked = liveVoiceEnabled,
            onCheckedChange = {
                liveVoiceEnabled = it
                LiveVoicePreferences.setEnabled(context, it)
            },
        )
        SettingsDivider()
        SettingsToggle(
            title = stringResource(R.string.brand_settings_blur_photos),
            hint = stringResource(R.string.brand_settings_blur_photos_hint),
            checked = blursPhotos,
            onCheckedChange = { BrandPhotoBlur.set(context, it) },
        )
        SettingsDivider()
        SettingsToggle(
            title = stringResource(R.string.brand_settings_hide_previews),
            hint = stringResource(R.string.brand_settings_hide_previews_hint),
            checked = notificationsHidden,
            onCheckedChange = {
                notificationsHidden = it
                BrandNotificationPrivacy.setHidden(context, it)
            },
        )
        SettingsDivider()
        SettingsToggle(
            title = stringResource(R.string.brand_settings_read_receipts),
            hint = stringResource(R.string.brand_settings_read_receipts_hint),
            checked = readReceiptsOn,
            onCheckedChange = { BrandReadReceipts.set(context, it) },
        )
        SettingsDivider()
        BlockedPeopleRow(viewModel, onClick = { onOpen(SettingsPage.Blocked) })
    }

    SettingsSection(stringResource(R.string.brand_settings_network)) {
        SettingsLink(
            title = stringResource(R.string.brand_antenna_title),
            hint = stringResource(R.string.brand_antenna_settings_hint),
            onClick = onOpenAntenna,
        )
        SettingsDivider()
        LocationSetting(dark)
        SettingsDivider()
        SettingsToggle(
            title = stringResource(R.string.brand_settings_tor),
            hint = stringResource(R.string.brand_settings_tor_hint),
            checked = tor.on,
            enabled = tor.available,
            status = if (tor.on) {
                when {
                    torStatus.running && torStatus.bootstrapPercent >= 100 -> SettingsForest
                    torStatus.running -> BrandPalette.Apricot
                    else -> SettingsDanger
                }
            } else null,
            onCheckedChange = tor::switchTo,
        ) {
            when {
                !tor.available -> SettingsNote(stringResource(R.string.brand_rooms_sheet_tor_unavailable))
                !tor.on -> SettingsNote(stringResource(R.string.brand_settings_tor_off), color = SettingsDanger)
            }
        }
        SettingsDivider()
        SettingsToggle(
            title = stringResource(R.string.brand_settings_background),
            hint = stringResource(R.string.brand_settings_background_hint),
            checked = backgroundEnabled,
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
            onCheckedChange = { SpamFilterPreferences.setEnabled(it) },
        )
        SettingsDivider()
        SettingsLink(
            title = stringResource(R.string.brand_settings_advanced),
            hint = stringResource(R.string.brand_settings_advanced_hint),
            onClick = { onOpen(SettingsPage.Advanced) },
        )
    }

    ShareAppSection()

    HelpSection()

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

/**
 * Rooms near me over the Internet: Meshmo's own location switch, the one the home card and the
 * room selector turn on. Turning it on brings the home card back after a "No thanks".
 */
@Composable
private fun LocationSetting(dark: Boolean) {
    val context = LocalContext.current
    val locationManager = remember(context) { LocationChannelManager.getInstance(context) }
    val appEnabled by locationManager.locationServicesEnabled.collectAsStateWithLifecycle()
    val systemEnabled by locationManager.systemLocationEnabled.collectAsStateWithLifecycle()
    val permissionState by locationManager.permissionState.collectAsStateWithLifecycle()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) {
            locationManager.syncPermissionState()
            locationManager.enableLocationServices()
        }
    }
    SettingsToggle(
        title = stringResource(R.string.brand_settings_location),
        hint = stringResource(R.string.brand_settings_location_hint),
        checked = appEnabled,
        onCheckedChange = { on ->
            if (on) {
                BrandLocationChoice.set(context, declined = false)
                locationManager.enableLocationServices()
                if (locationManager.syncPermissionState() != LocationChannelManager.PermissionState.AUTHORIZED) {
                    permission.launch(BrandPermissions.forRooms())
                }
            } else {
                locationManager.disableLocationServices()
            }
        },
    ) {
        if (appEnabled && !systemEnabled) SettingsNote(stringResource(R.string.brand_diagnostic_location_off), color = SettingsDanger)
        // Once refused for good, Android no longer asks: the phone's settings are the way back.
        if (appEnabled && permissionState != LocationChannelManager.PermissionState.AUTHORIZED) {
            AntennaButton(
                text = stringResource(R.string.brand_rooms_sheet_open_settings),
                dark = dark,
                filled = false,
                onClick = { openSystemSettings(context, BrandSystemSettings.APP_DETAILS) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}

@Composable
private fun LanguageRow() {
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
            Box(Modifier.weight(1f)) { SettingsTitle(stringResource(R.string.brand_settings_language)) }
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
private fun ShareAppSection() {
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
                        clipData = ClipData.newRawUri("", effect.apkUri)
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
    SettingsSection(stringResource(R.string.brand_settings_passmot)) {
        if (BrandPermissions.canShareOverWifi()) {
            SettingsLink(
                title = stringResource(R.string.brand_settings_share_wifi),
                hint = stringResource(R.string.brand_settings_share_wifi_hint),
                onClick = { apkViewModel.onEvent(ApkUiEvent.HotspotShareClicked) },
            )
            SettingsDivider()
        }
        SettingsLink(
            title = stringResource(R.string.brand_settings_share_other),
            hint = stringResource(R.string.brand_settings_share_other_hint),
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
private fun AdvancedSettings(onShowDebug: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { PoWPreferenceManager.init(context) }
    val powEnabled by PoWPreferenceManager.powEnabled.collectAsState()
    val powDifficulty by PoWPreferenceManager.powDifficulty.collectAsState()
    val torProvider = remember { ArtiTorManager.getInstance() }
    val torStatus by torProvider.statusFlow.collectAsState()

    SettingsSection(stringResource(R.string.brand_settings_pow_section)) {
        SettingsToggle(
            title = stringResource(R.string.brand_settings_pow),
            hint = stringResource(R.string.brand_settings_pow_hint),
            checked = powEnabled,
            onCheckedChange = { PoWPreferenceManager.setPowEnabled(it) },
        )
        if (powEnabled) {
            SettingsDivider()
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SettingsTitle(stringResource(R.string.brand_settings_pow_level)) }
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
        SettingsSection(stringResource(R.string.brand_settings_tor)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SettingsTitle(
                    if (torStatus.running) {
                        stringResource(R.string.brand_settings_tor_connected, torStatus.bootstrapPercent)
                    } else {
                        stringResource(R.string.brand_settings_tor_disconnected)
                    },
                )
                if (torStatus.lastLogLine.isNotEmpty()) {
                    SettingsNote(torStatus.lastLogLine.take(120))
                }
            }
        }
    }

    SettingsSection(stringResource(R.string.brand_settings_diagnostics)) {
        SettingsLink(
            title = stringResource(R.string.brand_settings_debug),
            hint = stringResource(R.string.brand_settings_debug_hint),
            onClick = onShowDebug,
        )
    }
}

// Building blocks

@Composable
internal fun SettingsBand(title: String, dark: Boolean, onClose: (() -> Unit)? = null, onBack: (() -> Unit)? = null) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(BrandPalette.Forest)
                .padding(start = if (onBack != null) 8.dp else 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.brand_settings_back), tint = BrandPalette.Ivory)
                }
            }
            Text(
                text = title,
                color = BrandPalette.Ivory,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.clip(CircleShape).background(BrandPalette.Ivory.copy(alpha = 0.14f)),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.brand_settings_close), tint = BrandPalette.Ivory)
                }
            }
        }
        PaperEdge(dark)
    }
}

@Composable
internal fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(
        text = title.uppercase(),
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.5.sp,
        color = SettingsMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp).semantics { heading() },
    )
    SettingsCard(content = content)
}

/** A white rounded card, as under a section label. */
@Composable
internal fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(brandShades.card)
            .border(BorderStroke(1.dp, SettingsLine), RoundedCornerShape(16.dp)),
        content = content,
    )
}

/** bitchat's Tor preference, switched from the settings and from the room selector alike. */
@Stable
internal class BrandTorSwitch(val available: Boolean, initial: TorMode, private val save: (TorMode) -> Unit) {
    var mode by mutableStateOf(initial)
        private set
    val on: Boolean get() = mode == TorMode.ON

    fun switchTo(enabled: Boolean) {
        mode = if (enabled) TorMode.ON else TorMode.OFF
        save(mode)
    }
}

@Composable
internal fun rememberBrandTorSwitch(): BrandTorSwitch {
    val context = LocalContext.current
    return remember {
        BrandTorSwitch(ArtiTorManager.getInstance().isTorAvailable(), TorPreferenceManager.get(context)) {
            TorPreferenceManager.set(context, it)
        }
    }
}

@Composable
internal fun SettingsDivider() {
    Box(Modifier.padding(start = 14.dp).fillMaxWidth().height(1.dp).background(SettingsLine))
}

@Composable
internal fun SettingsTitle(text: String) {
    Text(text = text, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = brandShades.text)
}

@Composable
internal fun SettingsNote(text: String, color: Color = SettingsMuted) {
    Text(text = text, fontSize = 13.sp, lineHeight = 17.sp, color = color)
}

@Composable
internal fun SettingsToggle(
    title: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    status: Color? = null,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxWidth()
            // One control for screen readers: the switch below only shows the state.
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsTitle(title)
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
                onCheckedChange = null,
                enabled = enabled,
                modifier = Modifier.minimumInteractiveComponentSize(),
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

/** Help and abuse reports, contact and terms, on Meshmo's website in the phone's language. */
@Composable
private fun HelpSection() {
    val uriHandler = LocalUriHandler.current
    SettingsSection(stringResource(R.string.brand_settings_help_section)) {
        SettingsLink(
            title = stringResource(R.string.brand_settings_help),
            hint = stringResource(R.string.brand_settings_help_hint),
            onClick = { runCatching { uriHandler.openUri(BrandSite.help) } },
        )
        SettingsDivider()
        SettingsLink(
            title = stringResource(R.string.brand_settings_contact),
            hint = stringResource(R.string.brand_settings_contact_hint),
            onClick = { runCatching { uriHandler.openUri("mailto:${BrandReportRules.ADDRESS}") } },
        )
        SettingsDivider()
        SettingsLink(
            title = stringResource(R.string.brand_settings_terms),
            hint = stringResource(R.string.brand_settings_terms_hint),
            onClick = { runCatching { uriHandler.openUri(BrandSite.terms) } },
        )
    }
}

@Composable
internal fun SettingsLink(title: String, hint: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SettingsTitle(title)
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
            .selectableGroup()
            .clip(RoundedCornerShape(12.dp))
            .background(brandShades.field)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, (label, selected) ->
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = if (!selected) brandShades.text else if (dark) MaterialTheme.colorScheme.onPrimary else BrandPalette.Ivory,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (selected) SettingsForest else Color.Transparent)
                    .selectable(selected = selected, role = Role.RadioButton) { onSelect(index) }
                    .padding(vertical = 8.dp),
            )
        }
    }
}
