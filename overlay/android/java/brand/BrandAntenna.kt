package com.bitchat.android.brand

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.BitchatBottomSheet
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.QRCodeImage
import com.bitchat.android.ui.ScannerView
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

private const val ANTENNA_GUIDE_URL = "https://meshmo.app/antennes/"
private val AntennaApricot = Color(0xFFF3A46B)
private val AntennaPale = Color(0xFFEEF3EF)
private val AntennaSand = Color(0xFFEDE8DC)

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
                .background(if (dark) SettingsNight else SettingsIvory)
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
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 8.dp)
            .fillMaxWidth()
            .height(210.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(AntennaPale),
    ) {
        BrandAntennaDrawing(stringResource(R.string.brand_antenna_drawing), Modifier.padding(horizontal = 12.dp))
    }
    Text(
        text = stringResource(R.string.brand_antenna_intro_title),
        fontSize = 26.sp,
        lineHeight = 29.sp,
        fontWeight = FontWeight.ExtraBold,
        color = SettingsForest,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp).semantics { heading() },
    )
    Text(
        text = stringResource(R.string.brand_antenna_intro_body),
        fontSize = 16.sp,
        lineHeight = 23.sp,
        color = SettingsMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp),
    )
    AntennaCard(dark, Modifier.padding(top = 18.dp)) {
        RangeRow(stringResource(R.string.brand_antenna_range_bluetooth), stringResource(R.string.brand_antenna_range_bluetooth_value), dark, strong = false)
        SettingsDivider()
        RangeRow(stringResource(R.string.brand_antenna_range_antenna), stringResource(R.string.brand_antenna_range_antenna_value), dark, strong = true)
    }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 28.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AntennaButton(
            text = stringResource(R.string.brand_antenna_find),
            dark = dark,
            onClick = onFind,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            large = true,
        )
        AntennaLinkButton(stringResource(R.string.brand_antenna_which), Modifier.fillMaxWidth()) {
            runCatching { uriHandler.openUri(ANTENNA_GUIDE_URL) }
        }
    }
}

@Composable
private fun RangeRow(label: String, value: String, dark: Boolean, strong: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Box(Modifier.weight(1f)) { SettingsTitle(label, dark) }
        Text(
            text = value,
            fontSize = 15.sp,
            fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal,
            color = if (strong) SettingsRust else SettingsMuted,
        )
    }
}

// Link an antenna

@Composable
private fun AntennaLink(dark: Boolean, onLinked: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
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
                // Between two antennas the line starts under the names, as in the mockup.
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
                do delay(8_000) while (!scanner.start())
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
                            .background(if (dark) Color.White.copy(alpha = 0.08f) else AntennaPale),
                    ) {
                        Text(digit.toString(), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = if (dark) SettingsIvory else SettingsInk)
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
        runCatching { uriHandler.openUri(ANTENNA_GUIDE_URL) }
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
        AntennaBadge(if (nearest) AntennaApricot else if (dark) Color.White.copy(alpha = 0.16f) else AntennaSand, if (nearest || !dark) SettingsInk else SettingsIvory)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = antenna.name,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = if (dark) SettingsIvory else SettingsInk,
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
        val action = when (blocker) {
            MeshmoAntennaBlocker.BLUETOOTH_OFF -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            MeshmoAntennaBlocker.LOCATION_OFF -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        }
        runCatching { context.startActivity(action.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        Unit
    }
    AntennaCard(dark, Modifier.padding(top = 18.dp)) {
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
    val owner = LocalLifecycleOwner.current
    var blocker by remember { mutableStateOf(MeshmoAntennaScanner.blocker(context, forScan)) }
    val refresh = remember(context, forScan) { { blocker = MeshmoAntennaScanner.blocker(context, forScan) } }
    DisposableEffect(context, owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        owner.lifecycle.addObserver(observer)
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply { addAction(LocationManager.MODE_CHANGED_ACTION) }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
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
            delay(5_000)
            value = SystemClock.elapsedRealtime()
        }
    }
    var confirmForget by remember { mutableStateOf(false) }
    val searchingMs = when {
        restartNeeded -> Long.MAX_VALUE
        else -> since?.let { (now - it).coerceAtLeast(0) } ?: 0L
    }
    val state = MeshmoAntennaRules.linkState(radio, searchingMs)

    SettingsSection(stringResource(R.string.brand_antenna_mine), dark) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            AntennaBadge(AntennaApricot, SettingsInk)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = MeshmoAntennaRules.displayName(antenna.name, antenna.address),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (dark) SettingsIvory else SettingsInk,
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
                        .background(if (dark) Color.White.copy(alpha = 0.1f) else AntennaSand)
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

    // The address exists once the transport runs; its first announce stamp takes minutes.
    // ENDED and FAILED cannot recover in this process, and neither can a transport built without a radio.
    val running = !restartNeeded && engine != MeshmoLxmf.Engine.ENDED && engine != MeshmoLxmf.Engine.FAILED
    val ready = engine == MeshmoLxmf.Engine.RUNNING && stampReady && address != null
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
                        color = AntennaApricot,
                        trackColor = if (dark) Color.White.copy(alpha = 0.1f) else AntennaSand,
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
        AntennaCard(dark, Modifier.padding(top = 18.dp)) {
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

/** A white rounded card without a section label. */
@Composable
private fun AntennaCard(dark: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (dark) SettingsNightCard else Color.White)
            .border(BorderStroke(1.dp, SettingsLine), RoundedCornerShape(16.dp)),
        content = content,
    )
}

/** The antenna symbol in a round badge. */
@Composable
private fun AntennaBadge(background: Color, tint: Color) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(40.dp).background(background, CircleShape)) {
        Icon(brandAntennaIcon(), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** Forest button, filled or outlined. Graphite theme: mint with dark text. */
@Composable
private fun AntennaButton(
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
            colors = ButtonDefaults.buttonColors(containerColor = SettingsForest, contentColor = if (dark) SettingsNight else SettingsIvory),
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
