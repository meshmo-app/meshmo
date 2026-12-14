package com.bitchat.android.brand

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bitchat.android.R

private const val BITCHAT_PACKAGE = "com.bitchat.droid"
private const val PREFS = "passmot_bitchat_notice"
private const val SNOOZED_UNTIL = "snoozed_until"
private const val SNOOZE_MS = 7L * 24 * 3600 * 1000

/** Installation is a hint, not evidence that bitchat is using Bluetooth. */
@Composable
fun BrandBitchatNoticeCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var visible by remember { mutableStateOf(shouldShow(context)) }

    // Checked again each time the app comes back, so removing bitchat hides the card.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) visible = shouldShow(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    if (!visible) return

    val rust = BrandPalette.Rust
    val colors = MaterialTheme.colorScheme
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp)
            .background(colors.surface, RoundedCornerShape(16.dp))
            .border(1.dp, rust.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(14.dp),
    ) {
        Text(
            stringResource(R.string.brand_bitchat_notice_title),
            color = if (brandIsDark()) BrandPalette.Apricot else rust,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(R.string.brand_bitchat_notice_body), color = colors.onSurface, fontSize = 15.sp)
        Text(stringResource(R.string.brand_bitchat_notice_fix), color = colors.onSurfaceVariant, fontSize = 15.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
            Button(
                onClick = { openSystemSettings(context, BrandSystemSettings.APP_DETAILS, packageName = BITCHAT_PACKAGE) },
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
            ) {
                Text(stringResource(R.string.brand_bitchat_notice_open), fontWeight = FontWeight.Bold)
            }
            TextButton(
                onClick = {
                    snooze(context)
                    visible = false
                },
                modifier = Modifier.heightIn(min = 44.dp),
            ) {
                Text(stringResource(R.string.brand_bitchat_notice_later), color = colors.primary, fontWeight = FontWeight.Bold)
            }
        }
    }
}

private fun shouldShow(context: Context): Boolean {
    val snoozedUntil = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(SNOOZED_UNTIL, 0L)
    return isBitchatInstalled(context) && System.currentTimeMillis() >= snoozedUntil
}

private fun snooze(context: Context) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit()
        .putLong(SNOOZED_UNTIL, System.currentTimeMillis() + SNOOZE_MS)
        .apply()
}

/** The manifest declares the package in `<queries>`, so this works on Android 11 and later. */
private fun isBitchatInstalled(context: Context): Boolean =
    try {
        context.packageManager.getPackageInfo(BITCHAT_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
