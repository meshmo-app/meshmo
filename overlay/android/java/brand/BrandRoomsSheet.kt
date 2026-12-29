package com.bitchat.android.brand

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.BitchatBottomSheet
import com.bitchat.android.geohash.ChannelID
import com.bitchat.android.geohash.GeohashBookmarksStore
import com.bitchat.android.geohash.GeohashChannel
import com.bitchat.android.geohash.GeohashChannelLevel
import com.bitchat.android.geohash.LocationChannelManager
import com.bitchat.android.nostr.NearbyNotesController
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.GeohashPickerActivity
import com.bitchat.android.ui.channelForManualGeohash
import java.util.Locale

private val SheetSelected: Color @Composable @ReadOnlyComposable get() = brandShades.pale

private val GEOHASH_ALPHABET = "0123456789bcdefghjkmnpqrstuvwxyz".toSet()
private const val MAX_GEOHASH_LENGTH = 12

private val NearbyLevels = listOf(
    GeohashChannelLevel.NEIGHBORHOOD,
    GeohashChannelLevel.CITY,
    GeohashChannelLevel.PROVINCE,
    GeohashChannelLevel.REGION,
)

/**
 * Meshmo's room selector, replacing bitchat's location sheet: around me over Bluetooth,
 * the areas near me over the Internet with a favorite star each (bitchat's bookmarks), the
 * favorites, a place code or the map to go elsewhere, location notes, Tor routing and the
 * location switch. Everything goes through bitchat's managers, as its own sheet does.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandRoomsSheet(
    viewModel: ChatViewModel,
    onDismiss: () -> Unit,
    onLocationNotesClick: (() -> Unit)?,
    /**
     * Opened from home's "Elsewhere" tile, whose rooms are already on home: going to another
     * place comes first, the usual list follows.
     */
    elsewhereFirst: Boolean = false,
    /** A room was picked, the one already selected included; the sheet must close. */
    onRoomChosen: () -> Unit = onDismiss,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val locationManager = remember(context) { LocationChannelManager.getInstance(context) }
    val bookmarksStore = remember(context) { GeohashBookmarksStore.getInstance(context) }
    val permissionState by locationManager.permissionState.collectAsStateWithLifecycle()
    val availableChannels by locationManager.availableChannels.collectAsStateWithLifecycle()
    val selected by locationManager.selectedChannel.collectAsStateWithLifecycle()
    val locationNames by locationManager.locationNames.collectAsStateWithLifecycle()
    val appLocationEnabled by locationManager.locationServicesEnabled.collectAsStateWithLifecycle()
    val systemLocationEnabled by locationManager.systemLocationEnabled.collectAsStateWithLifecycle()
    val bookmarks by bookmarksStore.bookmarks.collectAsStateWithLifecycle()
    val bookmarkNames by bookmarksStore.bookmarkNames.collectAsStateWithLifecycle()
    val counts by viewModel.geohashParticipantCounts.collectAsStateWithLifecycle()
    val connectedPeers by viewModel.connectedPeers.collectAsStateWithLifecycle()
    var permissionRefused by remember { mutableStateOf(false) }
    var customGeohash by remember { mutableStateOf("") }
    var customError by remember { mutableStateOf<String?>(null) }
    val invalidCode = stringResource(R.string.brand_rooms_sheet_invalid_code)

    val goTo: (String) -> Unit = { value ->
        val channel = channelForManualGeohash(value)
        if (channel != null) {
            locationManager.selectManual(channel)
            onRoomChosen()
        } else {
            customError = invalidCode
        }
    }
    val mapLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringExtra(GeohashPickerActivity.EXTRA_RESULT_GEOHASH)?.takeIf { it.isNotBlank() }?.let(goTo)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.any { it }) {
            locationManager.syncPermissionState()
            locationManager.enableLocationServices()
        } else {
            permissionRefused = true
        }
    }

    // Location only starts when the person asks for it, and stays off once they turn it off.
    val turnOnLocation = {
        locationManager.enableLocationServices()
        if (locationManager.syncPermissionState() != LocationChannelManager.PermissionState.AUTHORIZED) {
            permissionLauncher.launch(BrandPermissions.forRooms())
        }
    }

    DisposableEffect(lifecycleOwner, locationManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                locationManager.syncPermissionState() == LocationChannelManager.PermissionState.AUTHORIZED
            ) permissionRefused = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Same lifecycle as bitchat's sheet: live location while the sheet is open and the app in
    // front (it stops on pause), people counts sampled.
    LifecycleResumeEffect(appLocationEnabled, systemLocationEnabled, permissionState) {
        if (appLocationEnabled && systemLocationEnabled &&
            permissionState == LocationChannelManager.PermissionState.AUTHORIZED
        ) {
            locationManager.enableLocationChannels()
            locationManager.beginLiveRefresh()
        }
        onPauseOrDispose { locationManager.endLiveRefresh() }
    }
    LaunchedEffect(availableChannels, bookmarks) {
        viewModel.beginGeohashSampling(
            liveLocationGeohashes = availableChannels.map { it.geohash },
            userSelectedGeohashes = bookmarks,
        )
    }
    DisposableEffect(Unit) { onDispose { viewModel.endGeohashSampling() } }

    val nearby = NearbyLevels.mapNotNull { level -> availableChannels.firstOrNull { it.level == level } }
    val favorites = bookmarks.filterNot { gh -> nearby.any { it.geohash == gh } }
    val selectedGeohash = (selected as? ChannelID.Location)?.channel?.geohash
    // A place opened from a code, the map or a link, neither nearby nor a favorite.
    val chosenPlace = (selected as? ChannelID.Location)?.channel
        ?.takeIf { place -> nearby.none { it.geohash == place.geohash } && place.geohash !in bookmarks }

    val placeCode: @Composable () -> Unit = {
        PlaceCodeField(
            value = customGeohash,
            error = customError,
            onValueChange = { value ->
                customGeohash = value.lowercase().replace("#", "").filter { it in GEOHASH_ALPHABET }.take(MAX_GEOHASH_LENGTH)
                customError = null
            },
            onGo = { goTo(customGeohash) },
            onOpenMap = {
                val initial = customGeohash.ifBlank { selectedGeohash.orEmpty() }
                mapLauncher.launch(
                    Intent(context, GeohashPickerActivity::class.java)
                        .putExtra(GeohashPickerActivity.EXTRA_INITIAL_GEOHASH, initial)
                )
            },
        )
    }

    BitchatBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 32.dp),
        ) {
            if (elsewhereFirst) {
                Text(
                    text = stringResource(R.string.brand_rooms_sheet_elsewhere),
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = brandShades.title,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.brand_rooms_elsewhere_intro),
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp, end = 8.dp),
                )
                placeCode()
                Text(
                    text = stringResource(R.string.brand_rooms_elsewhere_example),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Box(
                    Modifier
                        .padding(start = 0.dp, end = 0.dp, top = 16.dp, bottom = 12.dp)
                        .fillMaxWidth()
                        .height(6.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
            } else {
                Text(
                    text = stringResource(R.string.brand_rooms_section),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(bottom = 10.dp).semantics { heading() },
                )
            }

            MeshRoomRow(
                count = connectedPeers.count { it != viewModel.myPeerID },
                isSelected = selected is ChannelID.Mesh,
                onClick = { locationManager.select(ChannelID.Mesh); onRoomChosen() },
            )

            SectionLabel(stringResource(R.string.brand_rooms_sheet_nearby))
            if (nearby.isEmpty()) {
                NearbyRoomsStatus(
                    waiting = appLocationEnabled && systemLocationEnabled &&
                        permissionState == LocationChannelManager.PermissionState.AUTHORIZED,
                    needsSettings = appLocationEnabled && (permissionRefused || !systemLocationEnabled),
                    onTurnOn = turnOnLocation,
                    onOpenSettings = {
                        // No new task here: the page opens on top of the app's own task.
                        openSystemSettings(
                            context,
                            if (!systemLocationEnabled) BrandSystemSettings.LOCATION else BrandSystemSettings.APP_DETAILS,
                            newTask = false,
                        )
                    },
                )
            } else {
                nearby.forEach { channel ->
                    val level = stringResource(levelName(channel.level))
                    val name = locationNames[channel.level]
                    AreaRoomRow(
                        title = if (name != null) stringResource(R.string.brand_rooms_sheet_area_title, level, name) else level,
                        coverage = coverage(channel.geohash.length),
                        count = counts[channel.geohash] ?: 0,
                        isSelected = selectedGeohash == channel.geohash,
                        isFavorite = channel.geohash in bookmarks,
                        // Known to come from the position: turning it off leaves the room.
                        onClick = { if (locationManager.selectNearby(channel)) onRoomChosen() },
                        onToggleFavorite = { bookmarksStore.toggle(channel.geohash) },
                    )
                }
            }

            chosenPlace?.let { place ->
                SectionLabel(stringResource(R.string.brand_rooms_sheet_chosen))
                AreaRoomRow(
                    title = "#${place.geohash}",
                    coverage = coverage(place.geohash.length),
                    count = counts[place.geohash] ?: 0,
                    isSelected = true,
                    isFavorite = false,
                    onClick = onRoomChosen,
                    onToggleFavorite = { bookmarksStore.toggle(place.geohash) },
                )
            }

            if (favorites.isNotEmpty()) {
                SectionLabel(stringResource(R.string.brand_rooms_sheet_favorites))
                favorites.forEach { geohash ->
                    LaunchedEffect(geohash) { bookmarksStore.resolveNameIfNeeded(geohash) }
                    AreaRoomRow(
                        title = bookmarkNames[geohash] ?: "#$geohash",
                        coverage = coverage(geohash.length),
                        count = counts[geohash] ?: 0,
                        isSelected = selectedGeohash == geohash,
                        isFavorite = true,
                        onClick = { locationManager.selectManual(GeohashChannel(geohashLevel(geohash), geohash)); onRoomChosen() },
                        onToggleFavorite = { bookmarksStore.toggle(geohash) },
                    )
                }
            }

            if (!elsewhereFirst) {
                SectionLabel(stringResource(R.string.brand_rooms_sheet_elsewhere))
                placeCode()
            }

            SectionLabel(stringResource(R.string.brand_rooms_sheet_more_section))
            // Opened from home, there is no notes screen to hand over to.
            if (onLocationNotesClick != null && BrandPermissions.canUsePlaceNotes()) {
                LinkRow(
                    title = stringResource(R.string.brand_rooms_sheet_notes),
                    subtitle = stringResource(R.string.brand_rooms_sheet_notes_hint),
                    onClick = {
                        locationManager.refreshChannels()
                        NearbyNotesController.shared.reveal()
                        onDismiss()
                        onLocationNotesClick()
                    },
                )
            }
            TorRow()
            if (appLocationEnabled) {
                TextButton(onClick = { locationManager.disableLocationServices() }, modifier = Modifier.padding(top = 6.dp)) {
                    Text(stringResource(R.string.brand_rooms_sheet_disable_location), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Go to any place by its geohash code or on the map, as bitchat's teleport does. */
@Composable
private fun PlaceCodeField(
    value: String,
    error: String?,
    onValueChange: (String) -> Unit,
    onGo: () -> Unit,
    onOpenMap: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(end = 8.dp, top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                prefix = { Text("#") },
                placeholder = { Text(stringResource(R.string.brand_rooms_sheet_place_code)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onGo() }),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = onGo,
                enabled = value.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Forest),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.brand_rooms_sheet_go), fontWeight = FontWeight.Bold) }
        }
        if (error != null) {
            Text(error, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        }
        TextButton(onClick = onOpenMap, contentPadding = PaddingValues(0.dp)) {
            Icon(Icons.Outlined.Map, contentDescription = null, tint = SettingsRust, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.brand_rooms_sheet_map), color = SettingsRust, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
private fun LinkRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(end = 8.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
            Text(subtitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Tor routing for the Internet rooms, the same preference as bitchat's sheet. */
@Composable
private fun TorRow() {
    val tor = rememberBrandTorSwitch()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            // One control for screen readers: the switch only shows the state.
            .toggleable(value = tor.on, enabled = tor.available, role = Role.Switch, onValueChange = tor::switchTo)
            .heightIn(min = 56.dp)
            .padding(end = 8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.brand_rooms_sheet_tor), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
            Text(
                stringResource(if (tor.available) R.string.brand_rooms_sheet_tor_hint else R.string.brand_rooms_sheet_tor_unavailable),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = tor.on,
            enabled = tor.available,
            onCheckedChange = null,
            modifier = Modifier.minimumInteractiveComponentSize(),
            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
        )
    }
}

@Composable
private fun MeshRoomRow(count: Int, isSelected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 8.dp)
            .background(if (isSelected) SheetSelected else Color.Transparent, RoundedCornerShape(12.dp))
            .semantics { selected = isSelected }
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        BrandRoomDisc(BrandRoomPaper.FOREST, Icons.Filled.Bluetooth, size = 40.dp)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.brand_room_title), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
            Text(stringResource(R.string.brand_rooms_sheet_mesh_subtitle, people(count)), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isSelected) Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun people(count: Int): String = pluralStringResource(R.plurals.brand_rooms_people, count, count)

@Composable
private fun AreaRoomRow(
    title: String,
    coverage: String,
    count: Int,
    isSelected: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f).semantics { selected = isSelected }.clickable(onClick = onClick).padding(vertical = 8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.brand_rooms_sheet_people, coverage, people(count)), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (isSelected) Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
        IconButton(onClick = onToggleFavorite) {
            Icon(
                imageVector = if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                contentDescription = stringResource(if (isFavorite) R.string.brand_rooms_sheet_unfavorite else R.string.brand_rooms_sheet_favorite),
                tint = if (isFavorite) SettingsRust else BrandPalette.Stone,
            )
        }
    }
}

/** Location permission and system settings remain required for nearby rooms. */
@Composable
private fun NearbyRoomsStatus(
    waiting: Boolean,
    needsSettings: Boolean,
    onTurnOn: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(end = 8.dp, top = 4.dp, bottom = 6.dp)) {
        Text(stringResource(R.string.brand_rooms_sheet_location_explainer), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when {
            waiting -> CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            needsSettings -> LocationButton(R.string.brand_rooms_sheet_open_settings, onOpenSettings)
            else -> LocationButton(R.string.brand_rooms_sheet_enable_location, onTurnOn)
        }
    }
}

@Composable
private fun LocationButton(@StringRes label: Int, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Apricot, contentColor = BrandPalette.Ink),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
    ) {
        Text(stringResource(label), fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 18.dp, bottom = 2.dp).semantics { heading() },
    )
}

/** The level whose cells are as long as [geohash]; a length without a level counts as a city. */
internal fun geohashLevel(geohash: String): GeohashChannelLevel =
    GeohashChannelLevel.values().firstOrNull { it.precision == geohash.length } ?: GeohashChannelLevel.CITY

internal fun levelName(level: GeohashChannelLevel): Int = when (level) {
    GeohashChannelLevel.BUILDING, GeohashChannelLevel.BLOCK -> R.string.brand_rooms_level_block
    GeohashChannelLevel.NEIGHBORHOOD -> R.string.brand_rooms_level_neighborhood
    GeohashChannelLevel.CITY -> R.string.brand_rooms_level_city
    GeohashChannelLevel.PROVINCE -> R.string.brand_rooms_level_province
    GeohashChannelLevel.REGION -> R.string.brand_rooms_level_region
}

/** Approximate width of a geohash cell, the same table bitchat shows in its own sheet. */
private fun coverage(precision: Int): String {
    val meters = when (precision) {
        2 -> 1_250_000.0
        3 -> 156_000.0
        4 -> 39_100.0
        5 -> 4_890.0
        6 -> 1_220.0
        7 -> 153.0
        8 -> 38.2
        9 -> 4.77
        10 -> 1.19
        else -> if (precision <= 1) 5_000_000.0 else 1.19 * Math.pow(0.25, (precision - 10).toDouble())
    }
    val km = meters / 1000.0
    return when {
        km >= 100 -> "~${String.format(Locale.getDefault(), "%.0f", km)} km"
        km >= 1 -> "~${String.format(Locale.getDefault(), "%.1f", km)} km"
        else -> "~${String.format(Locale.getDefault(), "%.0f", meters)} m"
    }
}
