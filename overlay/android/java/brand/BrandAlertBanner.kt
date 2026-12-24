package com.bitchat.android.brand

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitchat.android.R
import com.bitchat.android.ui.debug.DebugPreferenceManager

/** The band under home's header while Bluetooth is off; a tap asks Android to turn it on. */
@Composable
internal fun BluetoothOffBanner() {
    if (BrandDemo.active) return
    val context = LocalContext.current
    var off by remember { mutableStateOf(isBluetoothOff(context)) }
    RadioSettingsEffect { off = isBluetoothOff(context) }
    if (!off) return
    val page = MaterialTheme.colorScheme.background
    val tint = SettingsDanger.copy(alpha = 0.12f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                // Goes up behind the band's torn edge, whose gaps show it; the list scrolls underneath.
                val top = Offset(0f, -BrandPaperEdgeHeight.toPx())
                val area = Size(size.width, size.height - top.y)
                drawRect(page, top, area)
                drawRect(tint, top, area)
            }
            .clickable(onClickLabel = stringResource(R.string.brand_alert_turn_on), role = Role.Button) {
                turnBluetoothOn(context)
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Icon(Icons.Filled.BluetoothDisabled, contentDescription = null, tint = SettingsDanger, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.brand_alert_bluetooth_off), color = SettingsDanger, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.brand_alert_unreachable), color = SettingsDanger, fontSize = 13.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = SettingsDanger, modifier = Modifier.size(24.dp))
    }
}

/** Android's own "turn on Bluetooth?" window, or the Bluetooth settings when it cannot open. */
private fun turnBluetoothOn(context: Context) {
    runCatching {
        @Suppress("MissingPermission") // Without the permission it throws, and the settings open.
        context.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    }.onFailure { openSystemSettings(context, BrandSystemSettings.BLUETOOTH) }
}

/** False on a phone without Bluetooth, and when bitchat's debug tools turned its Bluetooth off. */
private fun isBluetoothOff(context: Context): Boolean {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return false
    return !adapter.isEnabled && DebugPreferenceManager.getBleEnabled(true)
}
