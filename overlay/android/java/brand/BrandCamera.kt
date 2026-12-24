package com.bitchat.android.brand

import android.Manifest
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.bitchat.android.R
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.google.accompanist.permissions.shouldShowRationale

/** The camera permission of the scan screens. */
internal class BrandCamera(
    val isGranted: Boolean,
    /** Android no longer shows its question: only the phone's settings can allow the camera. */
    val needsSettings: Boolean,
    val ask: () -> Unit,
)

@OptIn(ExperimentalPermissionsApi::class)
@Composable
internal fun rememberBrandCamera(): BrandCamera {
    var refused by remember { mutableStateOf(false) }
    val permission = rememberPermissionState(Manifest.permission.CAMERA) { granted -> refused = !granted }
    val status = permission.status
    return BrandCamera(status.isGranted, refused && !status.shouldShowRationale, permission::launchPermissionRequest)
}

/** Asks for the camera, or opens the app's page in the phone's settings after a final refusal. */
@Composable
internal fun BrandCameraButton(camera: BrandCamera, dark: Boolean) {
    val context = LocalContext.current
    AntennaButton(
        text = stringResource(if (camera.needsSettings) R.string.brand_diagnostic_settings else R.string.brand_bluetooth_action),
        dark = dark,
        onClick = { if (camera.needsSettings) openSystemSettings(context, BrandSystemSettings.APP_DETAILS) else camera.ask() },
        modifier = Modifier.heightIn(min = 48.dp),
    )
}
