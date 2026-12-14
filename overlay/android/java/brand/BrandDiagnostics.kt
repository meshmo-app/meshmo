package com.bitchat.android.brand

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bitchat.android.R
import com.bitchat.android.onboarding.PermissionManager

private data class BrandRadioSnapshot(
    val available: Boolean, val authorized: Boolean, val enabled: Boolean?, val locationEnabled: Boolean,
)

private fun readBrandRadio(context: Context): BrandRadioSnapshot {
    // Debug demo: radios shown as ready, without reading or starting anything.
    if (BrandDemo.active) return BrandRadioSnapshot(available = true, authorized = true, enabled = true, locationEnabled = true)
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    val authorized = PermissionManager(context).areRequiredPermissionsGranted()
    // Do not access protected adapter properties before permission has been granted.
    val enabled = if (authorized) runCatching {
        when (adapter?.state) {
            BluetoothAdapter.STATE_ON -> true
            BluetoothAdapter.STATE_OFF -> false
            else -> null
        }
    }.getOrNull() else null
    val location = context.getSystemService(LocationManager::class.java)
    return BrandRadioSnapshot(adapter != null, authorized, enabled,
        location != null && LocationManagerCompat.isLocationEnabled(location))
}

/** A page of the phone's settings the app sends people to. */
internal enum class BrandSystemSettings { BLUETOOTH, LOCATION, APP_DETAILS }

/**
 * Opens [page]; [packageName] is the app whose page [BrandSystemSettings.APP_DETAILS] shows.
 * A phone that lacks the page ignores the tap. [newTask] opens it outside the app's own task.
 */
internal fun openSystemSettings(
    context: Context,
    page: BrandSystemSettings,
    packageName: String = context.packageName,
    newTask: Boolean = true,
) {
    val intent = when (page) {
        BrandSystemSettings.BLUETOOTH -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        BrandSystemSettings.LOCATION -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        BrandSystemSettings.APP_DETAILS ->
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    }
    if (newTask) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

/** Calls [onChange] when the screen resumes and when Bluetooth or location is switched. */
@Composable
internal fun RadioSettingsEffect(onChange: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val currentOnChange by rememberUpdatedState(onChange)
    DisposableEffect(context, owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) currentOnChange()
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = currentOnChange()
        }
        owner.lifecycle.addObserver(observer)
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
}

/**
 * Observes OS settings and existing peer counts; never starts a second BLE scanner.
 * [antennaLinked] adds the long-range line, which opens the antenna screen like the
 * "Antenna" button of the details.
 */
@Composable
fun BrandDiagnosticsCard(peerCount: Int, antennaLinked: Boolean = false, onOpenAntenna: (() -> Unit)? = null) {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(readBrandRadio(context)) }
    var expanded by remember { mutableStateOf(false) }
    RadioSettingsEffect { snapshot = readBrandRadio(context) }
    val state = brandRadioState(snapshot.available, snapshot.authorized, snapshot.enabled, snapshot.locationEnabled, peerCount)
    val (title, help) = when (state) {
        BrandRadioState.UNAVAILABLE -> R.string.brand_diagnostic_unavailable to R.string.brand_diagnostic_unavailable_help
        BrandRadioState.DENIED -> R.string.brand_diagnostic_denied to R.string.brand_diagnostic_denied_help
        BrandRadioState.OFF -> R.string.brand_diagnostic_off to R.string.brand_diagnostic_off_help
        BrandRadioState.LOCATION_OFF -> R.string.brand_diagnostic_location_off to R.string.brand_diagnostic_location_off_help
        BrandRadioState.STARTING -> R.string.brand_diagnostic_starting to R.string.brand_diagnostic_starting_help
        BrandRadioState.READY -> R.string.brand_diagnostic_ready to R.string.brand_diagnostic_ready_help
        BrandRadioState.PEERS -> R.string.brand_diagnostic_peers to R.string.brand_diagnostic_peers_help
    }
    Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Column(Modifier.weight(1f).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.brand_diagnostic_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(title), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(if (expanded) R.string.brand_diagnostic_hide else R.string.brand_diagnostic_show),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
        if (antennaLinked && onOpenAntenna != null) {
            val rust = SettingsRust
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = stringResource(R.string.brand_antenna_title), role = Role.Button, onClick = onOpenAntenna)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 20.dp),
            ) {
                Icon(brandAntennaIcon(), contentDescription = null, tint = rust, modifier = Modifier.size(18.dp))
                Text(
                    stringResource(R.string.brand_antenna_home_linked),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = rust,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
            }
        }
        if (expanded) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(help))
                Text(stringResource(R.string.brand_diagnostic_scope), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.brand_diagnostic_background), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.brand_bitchat_notice_body))
                Text(stringResource(R.string.brand_bitchat_notice_fix))
                TextButton(onClick = {
                    openSystemSettings(
                        context,
                        when (state) {
                            BrandRadioState.OFF -> BrandSystemSettings.BLUETOOTH
                            BrandRadioState.LOCATION_OFF -> BrandSystemSettings.LOCATION
                            else -> BrandSystemSettings.APP_DETAILS
                        },
                    )
                }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.brand_diagnostic_settings))
                }
                if (!antennaLinked && onOpenAntenna != null) {
                    TextButton(onClick = onOpenAntenna, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.brand_antenna_title))
                    }
                }
            }
        }
    }
}
