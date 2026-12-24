package com.bitchat.android.brand

import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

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
