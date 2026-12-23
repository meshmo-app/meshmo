package com.bitchat.android.brand

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.SystemClock
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.BitchatBottomSheet
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.QRCodeImage
import com.bitchat.android.ui.ScannerView
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private fun antennaGuideUrl(): String =
    "https://$ANTENNA_GUIDE_HOST" + if (Locale.getDefault().language == "fr") "/antennes/" else "/en/antennas/"
/** Where an antenna is ordered: the hardware part of the guide until the site has a shop page. */
private fun antennaOrderUrl(): String = antennaGuideUrl() + "#materiel"
private const val ANTENNA_GUIDE_HOST = "meshmo.app"
/** Community map of Reticulum interfaces (rmap.world), LoRa antennas included. */
private const val ANTENNA_MAP_URL = "https://rmap.world/"
/** Wait before asking the system again for a scan it refused. */
private const val SCAN_RETRY_MS = 8_000L
/** How often the time spent looking for the linked antenna is read again. */
private const val LINK_STATE_TICK_MS = 5_000L

private enum class AntennaPage { Main, Link, ShowCode, ScanCode }

/**
 * The antenna screens: what an antenna is, linking one over Bluetooth, its state, and the
 * long-range address with its QR code. Opens from the home card and from the settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandAntennaSheet(viewModel: ChatViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val dark = brandIsDark()
    val density = LocalDensity.current
    val antenna by MeshmoLxmf.antenna.collectAsStateWithLifecycle()
    var page by remember { mutableStateOf(AntennaPage.Main) }
    var bandHeight by remember { mutableStateOf(0.dp) }
    LaunchedEffect(Unit) { MeshmoLxmf.loadAntenna(context) }

    BitchatBottomSheet(onDismissRequest = onDismiss) {
        BackHandler(enabled = page != AntennaPage.Main) { page = AntennaPage.Main }
        Box(
            Modifier
                .fillMaxWidth()
                .brandEdgeSwipeBack(enabled = page != AntennaPage.Main) { page = AntennaPage.Main }
                .background(if (dark) BrandPalette.Night else BrandPalette.Ivory)
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(remember(page) { ScrollState(0) })
                    .padding(top = bandHeight, bottom = 32.dp),
            ) {
                when (page) {
                    AntennaPage.Main -> {
                        val linked = antenna
                        if (linked == null) AntennaIntro(dark, onFind = { page = AntennaPage.Link })
                        else AntennaLinked(linked, dark, onShowCode = { page = AntennaPage.ShowCode }, onScanCode = { page = AntennaPage.ScanCode })
                    }
                    AntennaPage.Link -> AntennaLink(dark, onLinked = { page = AntennaPage.Main })
                    AntennaPage.ShowCode -> AntennaShowCode(dark)
                    AntennaPage.ScanCode -> AntennaScanCode(dark, onOpen = { conversation ->
                        onDismiss()
                        viewModel.showPrivateChatSheet(conversation)
                    })
                }
            }
            // The band stays put; pages scroll under its torn edge.
            Box(Modifier.onSizeChanged { bandHeight = with(density) { it.height.toDp() } }) {
                val back = { page = AntennaPage.Main }
                when (page) {
                    AntennaPage.Main -> SettingsBand(stringResource(R.string.brand_antenna_title), dark, onClose = onDismiss)
                    AntennaPage.Link -> SettingsBand(stringResource(R.string.brand_antenna_link_title), dark, onBack = back)
                    AntennaPage.ShowCode -> SettingsBand(stringResource(R.string.brand_antenna_show_code), dark, onBack = back)
                    AntennaPage.ScanCode -> SettingsBand(stringResource(R.string.brand_antenna_scan_code), dark, onBack = back)
                }
            }
        }
    }
}

// First time: no antenna linked

@Composable
private fun AntennaIntro(dark: Boolean, onFind: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val nearby by MeshmoRelay.nearby.collectAsStateWithLifecycle()
    // Ordering and the community map need scripts, which the guide page keeps off: browser.
    val open: (String) -> Unit = { url -> runCatching { uriHandler.openUri(url) } }
    AntennaNearbyStatus(nearby, dark)
    OwnAntennaCard(dark, onOrder = { open(antennaOrderUrl()) }, onFind = onFind)
    AntennaMapCard(dark, onOpen = { open(ANTENNA_MAP_URL) })
}

/** Whether a nearby Meshmo lends us its antenna (MeshmoRelay). */
@Composable
private fun AntennaNearbyStatus(nearby: MeshmoRelay.Nearby?, dark: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).semantics(mergeDescendants = true) {},
    ) {
        BrandRoomDisc(BrandRoomPaper.APRICOT, brandAntennaIcon(), size = 46.dp, dimmed = nearby == null)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = stringResource(if (nearby != null) R.string.brand_antenna_nearby_title else R.string.brand_antenna_none_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (dark) BrandPalette.Ivory else BrandPalette.Ink,
            )
            Text(
                text = if (nearby != null) stringResource(R.string.brand_antenna_nearby_body, brandRelayDistance(nearby))
                    else stringResource(R.string.brand_antenna_none_body),
                fontSize = 14.sp,
                lineHeight = 19.sp,
                color = SettingsMuted,
            )
        }
    }
}

@Composable
private fun OwnAntennaCard(dark: Boolean, onOrder: () -> Unit, onFind: () -> Unit) {
    SettingsCard(dark, Modifier.padding(top = 4.dp)) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (dark) MaterialTheme.colorScheme.surfaceVariant else BrandPalette.Pale, RoundedCornerShape(12.dp))
                    .padding(vertical = 10.dp),
            ) {
                Image(
                    painter = painterResource(if (dark) R.drawable.passmot_antenne_kit_dark else R.drawable.passmot_antenne_kit),
                    contentDescription = null,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.widthIn(max = 280.dp).fillMaxWidth(),
                )
            }
            Text(
                text = stringResource(R.string.brand_antenna_own_title),
                fontSize = 22.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (dark) BrandPalette.Apricot else SettingsForest,
                modifier = Modifier.padding(top = 14.dp).semantics { heading() },
            )
            Text(
                text = stringResource(R.string.brand_antenna_own_body),
                fontSize = 15.sp,
                lineHeight = 20.sp,
                color = SettingsMuted,
                modifier = Modifier.padding(top = 4.dp),
            )
            AntennaButton(
                text = stringResource(R.string.brand_antenna_order),
                dark = dark,
                onClick = onOrder,
                modifier = Modifier.padding(top = 16.dp).fillMaxWidth().heightIn(min = 54.dp),
                large = true,
            )
            AntennaLinkButton(stringResource(R.string.brand_antenna_have_one), Modifier.fillMaxWidth().padding(top = 4.dp), onFind)
        }
    }
}

/** The community map. The picture is a drawing: its dots are not real antennas. */
@Composable
private fun AntennaMapCard(dark: Boolean, onOpen: () -> Unit) {
    SettingsCard(dark, Modifier.padding(top = 16.dp)) {
        Column(Modifier.clickable(onClick = onOpen)) {
            Image(
                painter = painterResource(if (dark) R.drawable.passmot_antenne_carte_dark else R.drawable.passmot_antenne_carte),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(96.dp),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(R.string.brand_antenna_map), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = SettingsForest)
                    SettingsNote(stringResource(R.string.brand_antenna_map_body))
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = SettingsMuted)
            }
        }
    }
}

/** "close by" in direct range, else how many phones away. */
@Composable
internal fun brandRelayDistance(nearby: MeshmoRelay.Nearby): String =
    if (nearby.hops == 0) stringResource(R.string.brand_far_room_distance_direct)
    else stringResource(R.string.brand_far_room_distance_away, nearby.phonesAway)

// Link an antenna

@Composable
private fun AntennaLink(dark: Boolean, onLinked: () -> Unit) {
    val context = LocalContext.current
    var showGuide by remember { mutableStateOf(false) }
    if (showGuide) AntennaGuidePage(onDismiss = { showGuide = false })
    val scope = rememberCoroutineScope()
    val (blocker, refresh) = rememberAntennaBlocker(forScan = true)
    val scanner = remember { MeshmoAntennaScanner(context) }
    val found by scanner.found.collectAsStateWithLifecycle()
    val scanning by scanner.scanning.collectAsStateWithLifecycle()
    var linking by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    DisposableEffect(blocker, linking) {
        if (blocker == MeshmoAntennaBlocker.NONE && linking == null) scanner.start()
        onDispose { scanner.stop() }
    }

    Text(
        text = stringResource(R.string.brand_antenna_link_intro),
        fontSize = 16.sp,
        lineHeight = 23.sp,
        color = SettingsMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
    )

    if (blocker != MeshmoAntennaBlocker.NONE) {
        AntennaBlocked(blocker, dark, refresh)
    } else {
        SettingsSection(stringResource(R.string.brand_antenna_found), dark) {
            found.forEachIndexed { index, antenna ->
                FoundRow(
                    antenna = antenna,
                    nearest = index == 0,
                    dark = dark,
                    linking = linking == antenna.address,
                    enabled = linking == null,
                    onLink = {
                        linking = antenna.address
                        failed = false
                        scope.launch {
                            // Bonding first: Android shows the PIN dialog, then the choice is stored.
                            val linked = scanner.bond(antenna.address) && suspendCancellableCoroutine<Boolean> { waiting ->
                                MeshmoLxmf.linkAntenna(context, antenna.address, antenna.name) { stored ->
                                    if (waiting.isActive) waiting.resume(stored)
                                }
                            }
                            if (linked) {
                                onLinked()
                            } else {
                                // Back to scanning, with the reason shown under the list.
                                linking = null
                                failed = true
                            }
                        }
                    },
                )
                // Between two antennas the line starts under the names, past the badge.
                if (index < found.lastIndex) Box(Modifier.padding(start = 52.dp)) { SettingsDivider() }
            }
            if (linking == null) {
                if (found.isNotEmpty()) SettingsDivider()
                Text(
                    text = stringResource(R.string.brand_antenna_searching),
                    fontSize = 14.sp,
                    color = SettingsMuted,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                )
            }
        }
        if (failed) {
            Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) {
                SettingsNote(stringResource(R.string.brand_antenna_link_failed), color = SettingsDanger)
            }
        }
        if (!scanning && linking == null) {
            // The system refused the scan (too many starts in a short time): try again, slowly.
            LaunchedEffect(Unit) {
                do delay(SCAN_RETRY_MS) while (!scanner.start())
            }
        }
    }

    SettingsSection(stringResource(R.string.brand_antenna_next), dark) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SettingsTitle(stringResource(R.string.brand_antenna_code_title), dark)
            Text(stringResource(R.string.brand_antenna_code_body), fontSize = 14.sp, lineHeight = 20.sp, color = SettingsMuted)
            // An example of the code, for the eye only.
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.clearAndSetSemantics { }) {
                "482915".forEach { digit ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(width = 34.dp, height = 44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (dark) Color.White.copy(alpha = 0.08f) else BrandPalette.Pale),
                    ) {
                        Text(digit.toString(), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = if (dark) BrandPalette.Ivory else BrandPalette.Ink)
                    }
                }
            }
        }
    }

    Text(
        text = stringResource(R.string.brand_antenna_missing),
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = SettingsMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp),
    )
    AntennaLinkButton(stringResource(R.string.brand_antenna_guide), Modifier.padding(horizontal = 8.dp)) {
        showGuide = true
    }
}

@Composable
private fun FoundRow(
    antenna: MeshmoAntennaScanner.Found,
    nearest: Boolean,
    dark: Boolean,
    linking: Boolean,
    enabled: Boolean,
    onLink: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        AntennaBadge(if (nearest) BrandPalette.Apricot else if (dark) Color.White.copy(alpha = 0.16f) else BrandPalette.Sand, if (nearest || !dark) BrandPalette.Ink else BrandPalette.Ivory)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = antenna.name,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = if (dark) BrandPalette.Ivory else BrandPalette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(
                    when {
                        linking -> R.string.brand_antenna_linking
                        MeshmoAntennaRules.proximity(antenna.rssi) == MeshmoAntennaRules.Proximity.NEAR -> R.string.brand_antenna_near
                        else -> R.string.brand_antenna_far
                    }
                ),
                fontSize = 13.sp,
                color = SettingsMuted,
            )
        }
        AntennaButton(
            text = stringResource(R.string.brand_antenna_link),
            dark = dark,
            onClick = onLink,
            enabled = enabled,
            filled = nearest,
            modifier = Modifier.heightIn(min = 48.dp),
        )
    }
}

/** Permission missing, Bluetooth or location off: the diagnostic wording, and a way out. */
@Composable
private fun AntennaBlocked(blocker: MeshmoAntennaBlocker, dark: Boolean, refresh: () -> Unit) {
    val context = LocalContext.current
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    val enable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    val (title, help) = when (blocker) {
        MeshmoAntennaBlocker.PERMISSION -> R.string.brand_diagnostic_denied to R.string.brand_diagnostic_denied_help
        MeshmoAntennaBlocker.BLUETOOTH_OFF -> R.string.brand_diagnostic_off to R.string.brand_diagnostic_off_help
        MeshmoAntennaBlocker.LOCATION_OFF -> R.string.brand_diagnostic_location_off to R.string.brand_diagnostic_location_off_help
        else -> R.string.brand_diagnostic_unavailable to R.string.brand_diagnostic_unavailable_help
    }
    val openSettings = {
        openSystemSettings(
            context,
            when (blocker) {
                MeshmoAntennaBlocker.BLUETOOTH_OFF -> BrandSystemSettings.BLUETOOTH
                MeshmoAntennaBlocker.LOCATION_OFF -> BrandSystemSettings.LOCATION
                else -> BrandSystemSettings.APP_DETAILS
            },
        )
    }
    SettingsCard(dark, Modifier.padding(top = 18.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsTitle(stringResource(title), dark)
            SettingsNote(stringResource(help))
            when (blocker) {
                MeshmoAntennaBlocker.PERMISSION, MeshmoAntennaBlocker.BLUETOOTH_OFF ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AntennaButton(
                            text = stringResource(R.string.brand_bluetooth_action),
                            dark = dark,
                            modifier = Modifier.heightIn(min = 48.dp),
                            onClick = {
                                runCatching {
                                    if (blocker == MeshmoAntennaBlocker.PERMISSION) {
                                        permissions.launch(MeshmoAntennaScanner.permissions(context).toTypedArray())
                                    } else {
                                        enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                                    }
                                }
                            },
                        )
                        AntennaLinkButton(stringResource(R.string.brand_diagnostic_settings), onClick = openSettings)
                    }
                MeshmoAntennaBlocker.LOCATION_OFF -> AntennaButton(
                    text = stringResource(R.string.brand_diagnostic_settings),
                    dark = dark,
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = openSettings,
                )
                else -> Unit
            }
        }
    }
}

/** Re-read on resume and when Bluetooth or location switches, as the diagnostic card does. */
@Composable
private fun rememberAntennaBlocker(forScan: Boolean = false): Pair<MeshmoAntennaBlocker, () -> Unit> {
    val context = LocalContext.current
    var blocker by remember { mutableStateOf(MeshmoAntennaScanner.blocker(context, forScan)) }
    val refresh = remember(context, forScan) { { blocker = MeshmoAntennaScanner.blocker(context, forScan) } }
    RadioSettingsEffect(refresh)
    return blocker to refresh
}

// Antenna linked

@Composable
private fun AntennaLinked(antenna: MeshmoLxmf.Antenna, dark: Boolean, onShowCode: () -> Unit, onScanCode: () -> Unit) {
    val context = LocalContext.current
    val radio by MeshmoLxmf.radio.collectAsStateWithLifecycle()
    val engine by MeshmoLxmf.engine.collectAsStateWithLifecycle()
    val stats by MeshmoLxmf.radioStats.collectAsStateWithLifecycle()
    val since by MeshmoLxmf.searchingSince.collectAsStateWithLifecycle()
    val restartNeeded by MeshmoLxmf.restartNeeded.collectAsStateWithLifecycle()
    val stampReady by MeshmoLxmf.stampReady.collectAsStateWithLifecycle()
    val address by MeshmoLxmf.address.collectAsStateWithLifecycle()
    val (blocker, _) = rememberAntennaBlocker()
    val now by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            delay(LINK_STATE_TICK_MS)
            value = SystemClock.elapsedRealtime()
        }
    }
    var confirmForget by remember { mutableStateOf(false) }
    val searchingMs = when {
        restartNeeded -> Long.MAX_VALUE
        else -> since?.let { (now - it).coerceAtLeast(0) } ?: 0L
    }
    val state = MeshmoAntennaRules.linkState(radio, searchingMs)

    AntennaStatusSection(antenna, state, blocker, stats, dark)

    // The address exists once the transport runs; its first announce stamp takes minutes.
    // ENDED and FAILED cannot recover in this process, and neither can a transport built without a radio.
    val running = !restartNeeded && engine != MeshmoLxmf.Engine.ENDED && engine != MeshmoLxmf.Engine.FAILED
    val ready = engine == MeshmoLxmf.Engine.RUNNING && stampReady && address != null
    val sharing by MeshmoRelay.sharing.collectAsStateWithLifecycle()
    SettingsSection(stringResource(R.string.brand_antenna_share_section), dark) {
        SettingsToggle(
            title = stringResource(R.string.brand_antenna_share),
            hint = stringResource(R.string.brand_antenna_share_hint),
            checked = sharing,
            dark = dark,
            onCheckedChange = { MeshmoRelay.setSharing(context, it) },
        )
    }

    AntennaAddressSection(ready, running, dark, onShowCode, onScanCode)

    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 22.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { confirmForget = true },
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.5.dp, SettingsDanger),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = SettingsDanger),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.brand_antenna_forget), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
        }
        Box(Modifier.padding(horizontal = 4.dp)) { SettingsNote(stringResource(R.string.brand_antenna_forget_note)) }
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text(stringResource(R.string.brand_antenna_forget_title)) },
            text = { Text(stringResource(R.string.brand_antenna_forget_note)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmForget = false
                    MeshmoLxmf.forgetAntenna(context)
                }) {
                    Text(stringResource(R.string.brand_antenna_forget_confirm), color = SettingsDanger, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmForget = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

/** The linked antenna: name, state, battery when the radio reports it, the fixed radio settings, airtime used. */
@Composable
private fun AntennaStatusSection(
    antenna: MeshmoLxmf.Antenna,
    state: MeshmoAntennaRules.LinkState,
    blocker: MeshmoAntennaBlocker,
    stats: MeshmoLxmf.RadioStats,
    dark: Boolean,
) {
    SettingsSection(stringResource(R.string.brand_antenna_mine), dark) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            AntennaBadge(BrandPalette.Apricot, BrandPalette.Ink)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = MeshmoAntennaRules.displayName(antenna.name, antenna.address),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (dark) BrandPalette.Ivory else BrandPalette.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val stateColor = when (state) {
                    MeshmoAntennaRules.LinkState.LINKED -> SettingsForest
                    MeshmoAntennaRules.LinkState.SEARCHING -> SettingsRust
                    else -> SettingsDanger
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(stateColor))
                    Text(
                        text = stringResource(
                            when (state) {
                                MeshmoAntennaRules.LinkState.LINKED -> R.string.brand_antenna_state_linked
                                MeshmoAntennaRules.LinkState.SEARCHING -> R.string.brand_antenna_state_searching
                                MeshmoAntennaRules.LinkState.OUT_OF_RANGE -> R.string.brand_antenna_state_out
                                MeshmoAntennaRules.LinkState.BLUETOOTH_UNAVAILABLE ->
                                    if (blocker == MeshmoAntennaBlocker.PERMISSION) R.string.brand_diagnostic_denied else R.string.brand_diagnostic_off
                            }
                        ),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = stateColor,
                    )
                }
            }
            // Only when the radio reports its battery; many boards have no gauge.
            stats.batteryPercent?.let { percent ->
                Text(stringResource(R.string.brand_antenna_battery, percent), fontSize = 15.sp, color = SettingsMuted)
            }
        }
        SettingsDivider()
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SettingsTitle(stringResource(R.string.brand_antenna_radio), dark)
            SettingsNote(stringResource(R.string.brand_antenna_radio_body))
        }
        stats.airtimePercent?.let { airtime ->
            SettingsDivider()
            Column(
                Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { SettingsTitle(stringResource(R.string.brand_antenna_airtime), dark) }
                    Text(
                        text = stringResource(
                            R.string.brand_antenna_airtime_value,
                            MeshmoAntennaRules.airtimePercent(airtime),
                            MeshmoAntennaRules.airtimePercent(MeshmoRadioProfile.AIRTIME_LIMIT_LONG),
                        ),
                        fontSize = 14.sp,
                        color = SettingsMuted,
                    )
                }
                // The text beside it says the same thing, so the gauge stays out of TalkBack.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (dark) Color.White.copy(alpha = 0.1f) else BrandPalette.Sand)
                        .clearAndSetSemantics { },
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(MeshmoAntennaRules.airtimeFraction(airtime))
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(SettingsForest),
                    )
                }
            }
        }
    }
}

/**
 * The long-range address: [ready], still being prepared ([running]) or waiting for a restart,
 * and the two buttons that show and scan a code.
 */
@Composable
private fun AntennaAddressSection(ready: Boolean, running: Boolean, dark: Boolean, onShowCode: () -> Unit, onScanCode: () -> Unit) {
    SettingsSection(stringResource(R.string.brand_antenna_address), dark) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(if (ready) 2.dp else 8.dp)) {
            when {
                ready -> {
                    SettingsTitle(stringResource(R.string.brand_antenna_address_ready), dark)
                    SettingsNote(stringResource(R.string.brand_antenna_address_ready_body))
                }
                running -> {
                    SettingsTitle(stringResource(R.string.brand_antenna_address_preparing), dark)
                    SettingsNote(stringResource(R.string.brand_antenna_address_preparing_body))
                    // The stamp is a search with no known end: the bar shows activity, not a share done.
                    LinearProgressIndicator(
                        color = BrandPalette.Apricot,
                        trackColor = if (dark) Color.White.copy(alpha = 0.1f) else BrandPalette.Sand,
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).clearAndSetSemantics { },
                    )
                }
                else -> SettingsNote(stringResource(R.string.brand_antenna_restart), color = SettingsDanger)
            }
        }
        SettingsDivider()
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AntennaButton(
                text = stringResource(R.string.brand_antenna_show_code),
                dark = dark,
                onClick = onShowCode,
                enabled = ready,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            )
            AntennaButton(
                text = stringResource(R.string.brand_antenna_scan_code),
                dark = dark,
                onClick = onScanCode,
                enabled = ready,
                filled = false,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            )
        }
    }
}

// My code, and scanning someone else's

@Composable
private fun AntennaShowCode(dark: Boolean) {
    val address by MeshmoLxmf.address.collectAsStateWithLifecycle()
    val qr = remember(address) { MeshmoLxmf.ownQr() }
    val label = stringResource(R.string.brand_antenna_address)
    Text(
        text = stringResource(R.string.brand_antenna_show_code_body),
        fontSize = 16.sp,
        lineHeight = 23.sp,
        color = SettingsMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
    )
    if (qr != null) {
        Box(Modifier.fillMaxWidth().padding(top = 18.dp), contentAlignment = Alignment.Center) {
            // Always black on white, whatever the theme: that is what cameras read best.
            Box(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .border(BorderStroke(1.dp, SettingsLine), RoundedCornerShape(16.dp))
                    .padding(12.dp)
                    .semantics { contentDescription = label },
            ) {
                QRCodeImage(data = qr, size = 260.dp)
            }
        }
    }
}

@OptIn(ExperimentalPermissionsApi::class)
@Composable
private fun AntennaScanCode(dark: Boolean, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val camera = rememberPermissionState(Manifest.permission.CAMERA)
    var invalid by remember { mutableStateOf(false) }
    // Name of the contact that already has the scanned address: said, never opened in silence.
    var linkedTo by remember { mutableStateOf<String?>(null) }
    Text(
        text = stringResource(R.string.brand_antenna_scan_code_body),
        fontSize = 16.sp,
        lineHeight = 23.sp,
        color = SettingsMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
    )
    if (camera.status.isGranted) {
        Box(
            Modifier
                .padding(start = 16.dp, end = 16.dp, top = 18.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Black),
        ) {
            // The scanner of the verification sheet; it reports each new code once.
            ScannerView(onScan = { text ->
                val scanned = MeshmoLxmfAddressCodec.parseQr(text.trim())
                if (scanned == null) {
                    invalid = true
                    linkedTo = null
                } else {
                    scope.launch {
                        val scan = withContext(Dispatchers.IO) {
                            runCatching { MeshmoLxmf.acceptScanned(context, scanned) }.getOrDefault(MeshmoLxmf.Scan.Refused)
                        }
                        invalid = scan == MeshmoLxmf.Scan.Refused
                        linkedTo = (scan as? MeshmoLxmf.Scan.LinkedTo)?.let { MeshmoLxmf.conversationName(it.contact) }
                        if (scan is MeshmoLxmf.Scan.Open) onOpen(scan.conversation)
                    }
                }
            })
        }
    } else {
        SettingsCard(dark, Modifier.padding(top = 18.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsNote(stringResource(R.string.brand_antenna_camera))
                AntennaButton(
                    text = stringResource(R.string.brand_bluetooth_action),
                    dark = dark,
                    onClick = { camera.launchPermissionRequest() },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
    if (invalid) {
        Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) {
            SettingsNote(stringResource(R.string.brand_antenna_scan_invalid), color = SettingsDanger)
        }
    }
    linkedTo?.let { name ->
        Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) {
            SettingsNote(stringResource(R.string.brand_lxmf_address_linked, name), color = SettingsRust)
        }
    }
}

// Building blocks

/** The antenna symbol in a round badge. */
@Composable
private fun AntennaBadge(background: Color, tint: Color) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(40.dp).background(background, CircleShape)) {
        Icon(brandAntennaIcon(), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** Forest button, filled or outlined. Graphite theme: mint with dark text. */
@Composable
internal fun AntennaButton(
    text: String,
    dark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = true,
    large: Boolean = false,
) {
    val label: @Composable () -> Unit = {
        Text(
            text = text,
            fontSize = if (large) 17.sp else 15.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
    val shape = RoundedCornerShape(if (large) 14.dp else 12.dp)
    val padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
    if (filled) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            contentPadding = padding,
            colors = ButtonDefaults.buttonColors(containerColor = SettingsForest, contentColor = if (dark) BrandPalette.Night else BrandPalette.Ivory),
            modifier = modifier,
            content = { label() },
        )
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            contentPadding = padding,
            border = BorderStroke(1.5.dp, if (enabled) SettingsForest else SettingsLine),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = SettingsForest),
            modifier = modifier,
            content = { label() },
        )
    }
}

/** A text link with a full-size touch target. */
@Composable
private fun AntennaLinkButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = SettingsForest, textAlign = TextAlign.Center)
    }
}

/**
 * The antenna guide of Meshmo's website, shown over the app. Scripts stay off and only the
 * guide's own site loads here: any other link opens in the browser.
 */
@Composable
private fun AntennaGuidePage(onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.brand_antenna_guide_close))
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { runCatching { uriHandler.openUri(antennaGuideUrl()) } }) {
                    Text(stringResource(R.string.brand_antenna_guide_browser), fontWeight = FontWeight.Bold)
                }
            }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val target = request.url
                                if (target.scheme == "https" && target.host == ANTENNA_GUIDE_HOST) return false
                                runCatching { uriHandler.openUri(target.toString()) }
                                return true
                            }
                        }
                        loadUrl(antennaGuideUrl())
                    }
                },
            )
        }
    }
}

