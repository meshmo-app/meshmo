package com.bitchat.android.brand

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.BitchatBottomSheet
import com.bitchat.android.features.file.FileUtils
import com.bitchat.android.features.media.ImageUtils
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The round "+" left of the composer. It gathers photo, camera and file in one sheet, as on
 * iOS, instead of a camera icon whose long press hides the second action.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandAttachButton(
    onImageReady: (String) -> Unit,
    onFileReady: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showSheet by remember { mutableStateOf(false) }
    var cameraPath by remember { mutableStateOf<String?>(null) }
    /** The photo on the confirmation screen, ready to be sent but not sent. */
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }

    val app = context.applicationContext
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val imageReady by rememberUpdatedState(onImageReady)
    val fileReady by rememberUpdatedState(onFileReady)
    // Decoding a photo or copying a file takes a moment: never on the main thread.
    fun prepare(ready: (String) -> Unit, work: () -> String?) {
        scope.launch {
            val path = withContext(Dispatchers.IO) { runCatching(work).getOrNull() }
            if (!path.isNullOrBlank()) ready(path)
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) prepare({ chosen = it }) { ImageUtils.downscaleAndSaveToAppFiles(app, uri) }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val path = cameraPath
        cameraPath = null
        if (path != null) {
            prepare({ chosen = it }) {
                try {
                    if (success) ImageUtils.downscalePathAndSaveToAppFiles(app, path) else null
                } finally {
                    runCatching { File(path).delete() }
                }
            }
        }
    }
    fun startCamera() {
        runCatching {
            val dir = File(context.filesDir, "images/outgoing").apply { mkdirs() }
            val file = File(dir, "camera_${System.currentTimeMillis()}.jpg")
            cameraPath = file.absolutePath
            camera.launch(FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file))
        }
    }
    // After a final refusal Android no longer asks: the next tap opens the phone's settings.
    var cameraRefused by remember { mutableStateOf(false) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraRefused = !granted && activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false
        if (granted) startCamera()
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) prepare(fileReady) { FileUtils.copyFileForSending(app, uri) }
    }

    val outgoing = LocalBrandOutgoing.current
    chosen?.let { path ->
        BrandPhotoConfirm(
            path = path,
            onCancel = {
                chosen = null
                scope.launch(Dispatchers.IO) { runCatching { File(path).delete() } }
            },
            onSend = { words ->
                // Null on a second tap: the photo is already on its way.
                if (chosen != null) {
                    chosen = null
                    imageReady(path)
                    outgoing?.sendTextAfter(path, words)
                }
            },
        )
    }

    val label = stringResource(R.string.brand_attach)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .clickable(onClickLabel = label) { showSheet = true },
    ) {
        Icon(Icons.Filled.Add, contentDescription = label, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(24.dp))
    }

    if (showSheet) {
        BitchatBottomSheet(onDismissRequest = { showSheet = false }) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding(),
            ) {
                AttachTile(Icons.Outlined.Image, stringResource(R.string.brand_attach_photo), Modifier.weight(1f)) {
                    showSheet = false
                    gallery.launch("image/*")
                }
                AttachTile(Icons.Outlined.PhotoCamera, stringResource(R.string.brand_attach_camera), Modifier.weight(1f)) {
                    showSheet = false
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        startCamera()
                    } else if (cameraRefused) {
                        openSystemSettings(context, BrandSystemSettings.APP_DETAILS)
                    } else {
                        cameraPermission.launch(Manifest.permission.CAMERA)
                    }
                }
                AttachTile(Icons.Outlined.Description, stringResource(R.string.brand_attach_file), Modifier.weight(1f)) {
                    showSheet = false
                    files.launch(arrayOf("*/*"))
                }
            }
        }
    }
}

@Composable
private fun AttachTile(icon: ImageVector, title: String, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .background(colors.surface, RoundedCornerShape(16.dp))
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 6.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(44.dp).background(colors.primary, CircleShape)) {
            Icon(icon, contentDescription = null, tint = BrandPalette.Apricot, modifier = Modifier.size(22.dp))
        }
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
    }
}
