package com.bitchat.android.brand

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bitchat.android.R

/**
 * Asks to let Meshmo run while the screen is off, in the look of the welcome screens.
 * [onContinue] opens Android's own window, which has the last word; [onDecline] is not asked again.
 */
@Composable
fun BrandBatteryScreen(enabled: Boolean, onContinue: () -> Unit, onDecline: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            StepContent(
                title = stringResource(R.string.brand_battery_title),
                body = stringResource(R.string.brand_battery_body),
                art = { StepImage(R.drawable.passmot_illustration_mains_transmission) },
            )
            Text(
                text = stringResource(R.string.brand_battery_details),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(16.dp))
        BrandWideButton(stringResource(R.string.brand_battery_action), enabled, onContinue)
        TextButton(
            onClick = onDecline,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.brand_battery_decline), fontWeight = FontWeight.SemiBold)
        }
    }
}
