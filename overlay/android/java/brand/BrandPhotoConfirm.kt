package com.bitchat.android.brand

import android.graphics.BitmapFactory
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.bitchat.android.R
import com.bitchat.android.ui.ChatHeaderHeight
import com.bitchat.android.ui.theme.BitchatFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The chosen photo, whole, before anything leaves the phone: the cross cancels, the arrow sends
 * it with the words typed under it, which follow in a message of their own.
 */
@Composable
internal fun BrandPhotoConfirm(path: String, onCancel: () -> Unit, onSend: (String) -> Unit) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        FullScreenWindow()
        val photo by produceState<ImageBitmap?>(null, path) {
            value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull() }
        }
        BrandPhotoConfirmPage(photo, LocalBrandOutgoing.current, onCancel, onSend)
    }
}

/** The dialog's window over the whole screen, with pale icons over the forest band. */
@Composable
private fun FullScreenWindow() {
    val view = LocalView.current
    val dark = brandIsDark()
    LaunchedEffect(view, dark) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = !dark
        }
    }
}

@Composable
internal fun BrandPhotoConfirmPage(photo: ImageBitmap?, outgoing: BrandOutgoing?, onCancel: () -> Unit, onSend: (String) -> Unit) {
    var words by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxSize()
            .background(brandShades.page),
    ) {
        // Forest behind the clock only: the torn edge of the header lets the page show under it.
        Spacer(
            Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .background(BrandPalette.Forest),
        )
        BrandHeaderRow(
            height = ChatHeaderHeight,
            onBack = onCancel,
            backLabel = stringResource(R.string.cancel),
            backIcon = Icons.Filled.Close,
            actions = {},
        ) { Destination(outgoing) }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            photo?.let {
                Image(
                    bitmap = it,
                    contentDescription = stringResource(R.string.brand_attach_photo),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.aspectRatio(it.width.toFloat() / it.height).clip(RoundedCornerShape(18.dp)),
                )
            }
        }
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp),
        ) {
            WordsField(words, onChange = { words = it }, modifier = Modifier.weight(1f))
            val label = stringResource(R.string.send_message)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(onClickLabel = label, role = Role.Button) { onSend(words) },
            ) {
                Icon(Icons.Filled.ArrowUpward, contentDescription = label, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(24.dp))
            }
        }
    }
}

/** Who gets the photo: the name of the person, or the room and who reads it. */
@Composable
private fun RowScope.Destination(outgoing: BrandOutgoing?) {
    val private = outgoing?.peerID != null
    Column(Modifier.weight(1f)) {
        Text(
            text = when {
                outgoing == null -> stringResource(R.string.send_message)
                private -> stringResource(R.string.brand_photo_to_person, outgoing.name)
                else -> stringResource(R.string.brand_photo_to_room, outgoing.name)
            },
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        if (outgoing != null) {
            Text(
                text = stringResource(if (private) R.string.brand_photo_private else R.string.brand_photo_public),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WordsField(words: String, onChange: (String) -> Unit, modifier: Modifier) {
    val touches = remember { MutableInteractionSource() }
    val focused by touches.collectIsFocusedAsState()
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    val hint = stringResource(R.string.brand_photo_words)
    BasicTextField(
        value = words,
        onValueChange = onChange,
        interactionSource = touches,
        maxLines = 5,
        textStyle = TextStyle(color = brandShades.text, fontSize = 16.sp, lineHeight = 21.sp, fontFamily = BitchatFontFamily),
        cursorBrush = SolidColor(colors.primary),
        modifier = modifier.semantics { contentDescription = hint },
        decorationBox = { field ->
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .background(brandShades.card, shape)
                    .border(if (focused) 2.dp else 1.dp, if (focused) colors.primary else colors.outline, shape)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                if (words.isEmpty()) Text(hint, fontSize = 16.sp, lineHeight = 21.sp, color = SettingsMuted)
                field()
            }
        },
    )
}
