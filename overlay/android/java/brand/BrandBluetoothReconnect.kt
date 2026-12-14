package com.bitchat.android.brand

import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.bitchat.android.mesh.BluetoothMeshService
import com.bitchat.android.service.MeshServiceHolder
import com.bitchat.android.ui.debug.DebugPreferenceManager

/**
 * Pauses the Bluetooth transport of the mesh service when the system adapter turns off, and
 * resumes it when the adapter is back on.
 *
 * The adapter can restart while only the foreground service is running. Only the service that
 * was paused is resumed, and the debug preference that turns Bluetooth off is respected.
 */
object BrandBluetoothReconnect {
    /** Called once by the Application, with itself as context: the receiver lasts as long as the process. */
    fun register(context: Context) {
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            private var pausedMesh: BluetoothMeshService? = null

            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
                val mesh = MeshServiceHolder.meshService
                when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                        if (mesh != null && pausedMesh !== mesh && DebugPreferenceManager.getBleEnabled(true)) {
                            pausedMesh = mesh
                            mesh.setBleTransportEnabled(false)
                        }
                    }
                    BluetoothAdapter.STATE_ON -> {
                        val paused = pausedMesh
                        pausedMesh = null
                        // A shutdown or account reset can replace the service while Bluetooth is off.
                        if (mesh != null && mesh === paused && mesh.isReusable() &&
                            DebugPreferenceManager.getBleEnabled(true)
                        ) {
                            mesh.setBleTransportEnabled(true)
                        }
                    }
                }
            }
        }, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
    }
}
