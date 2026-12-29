package com.bitchat.android.brand

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether a received photo stays blurred until I touch it. My own photos are never blurred, and a
 * photo I revealed stays clear until the app closes. A panic wipe keeps the choice.
 */
object BrandPhotoBlur {
    private const val PREFS = "meshmo_photo_blur"
    private const val KEY = "on"
    private const val SMALL_SIDE = 48
    private const val RADIUS = 3
    private const val PASSES = 3
    private var state: MutableStateFlow<Boolean>? = null
    private val revealed = mutableStateMapOf<String, Unit>()

    fun flow(context: Context): StateFlow<Boolean> = mutable(context)

    fun set(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY, on).apply()
        mutable(context).value = on
    }

    fun reveal(messageID: String) {
        revealed[messageID] = Unit
    }

    /** The sender's ID decides; the name only counts for a message without one, since anybody can take my name. */
    fun hides(message: BitchatMessage, nickname: String, myPeerID: String, on: Boolean): Boolean {
        val mine = message.senderPeerID?.let { it == myPeerID } ?: (message.sender == nickname)
        return on && !mine && message.id !in revealed
    }

    /** The photos to swipe through in full screen: those still blurred are left out. */
    fun openable(messages: List<BitchatMessage>, nickname: String, myPeerID: String, on: Boolean): List<String> =
        messages.filter { it.type == BitchatMessageType.Image && !hides(it, nickname, myPeerID, on) }
            .map { it.content.trim() }

    /** Works on every Android version, where Compose's own blur starts at Android 12. */
    internal fun blurred(photo: Bitmap): Bitmap {
        var small = photo
        while (maxOf(small.width, small.height) > SMALL_SIDE) {
            val scale = maxOf(0.5f, SMALL_SIDE.toFloat() / maxOf(small.width, small.height))
            small = Bitmap.createScaledBitmap(
                small, (small.width * scale).toInt().coerceAtLeast(1), (small.height * scale).toInt().coerceAtLeast(1), true
            )
        }
        val width = small.width
        val height = small.height
        var pixels = IntArray(width * height).also { small.getPixels(it, 0, width, 0, 0, width, height) }
        repeat(PASSES) { pixels = averaged(averaged(pixels, width, height, 1, 0), width, height, 0, 1) }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /** Each pixel becomes the average of its neighbours along one direction. */
    internal fun averaged(pixels: IntArray, width: Int, height: Int, stepX: Int, stepY: Int) = IntArray(pixels.size) { at ->
        val sums = IntArray(4)
        for (offset in -RADIUS..RADIUS) {
            val x = (at % width + offset * stepX).coerceIn(0, width - 1)
            val y = (at / width + offset * stepY).coerceIn(0, height - 1)
            val color = pixels[y * width + x]
            for (channel in 0..3) sums[channel] += (color ushr (channel * 8)) and 0xFF
        }
        (0..3).fold(0) { color, channel -> color or ((sums[channel] / (2 * RADIUS + 1)) shl (channel * 8)) }
    }

    @Synchronized
    private fun mutable(context: Context): MutableStateFlow<Boolean> = state
        ?: MutableStateFlow(prefs(context).getBoolean(KEY, true)).also { state = it }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

@Composable
internal fun brandPhotoBlurOn(): Boolean {
    val context = LocalContext.current
    val on by remember { BrandPhotoBlur.flow(context) }.collectAsState()
    return on
}

/** A received photo before it is touched. The first touch reveals it, the next one opens it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BrandBlurredPhoto(
    message: BitchatMessage,
    photo: Bitmap,
    onLongPress: (() -> Unit)?,
    modifier: Modifier,
    label: String = stringResource(R.string.brand_photo_reveal),
    description: String = stringResource(R.string.cd_image),
) {
    val blurred = remember(photo) { BrandPhotoBlur.blurred(photo).asImageBitmap() }
    Box(
        modifier.combinedClickable(
            role = Role.Button,
            onClick = { BrandPhotoBlur.reveal(message.id) },
            onLongClick = { onLongPress?.invoke() },
        ),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = blurred,
            contentDescription = description,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
        )
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            Text(
                label,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
