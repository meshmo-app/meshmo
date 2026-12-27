package com.bitchat.android.brand

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.ui.ChatViewModel

/** The user's name, at the top of the settings. */
@Composable
fun BrandNameSetting(viewModel: ChatViewModel) {
    val nickname by viewModel.nickname.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.brand_name_label),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = nickname,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        TextButton(onClick = { editing = true }) {
            Text(stringResource(R.string.brand_settings_change), fontWeight = FontWeight.Bold, color = brandShades.rust)
        }
    }

    if (editing) {
        var draft by remember { mutableStateOf(nickname) }
        val parsed = remember(draft) { BrandNicknameDraft(draft) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(stringResource(R.string.brand_name_title)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    isError = parsed.error != null,
                    supportingText = { BrandNicknameFeedback(parsed) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.brand_name_label)) },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = parsed.canSave,
                    onClick = { viewModel.setNickname(parsed.value); editing = false },
                ) { Text(stringResource(R.string.brand_menu_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editing = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

/** Wipe everything, at the bottom of the settings as on iOS; it keeps its confirmation. */
@Composable
fun BrandWipeSetting(viewModel: ChatViewModel, onWiped: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    val danger = MaterialTheme.colorScheme.error

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        OutlinedButton(
            onClick = { confirming = true },
            border = BorderStroke(1.dp, danger),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.brand_menu_wipe), color = danger, fontWeight = FontWeight.Bold)
        }
        Text(
            text = stringResource(R.string.brand_settings_wipe_note),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.panic_confirm_title)) },
            text = { Text(stringResource(R.string.panic_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onWiped()
                    viewModel.panicClearAllData()
                }) {
                    Text(stringResource(R.string.panic_confirm_action), color = danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

@Composable
internal fun BrandNicknameFeedback(draft: BrandNicknameDraft) {
    val lines = mutableListOf<String>()
    when (draft.error) {
        BrandNicknameDraft.Error.LENGTH -> lines.add(stringResource(R.string.brand_name_length))
        BrandNicknameDraft.Error.INVALID -> lines.add(stringResource(R.string.brand_name_invalid))
        BrandNicknameDraft.Error.ANNOUNCEMENT -> lines.add(stringResource(R.string.brand_name_bytes))
        null -> {
            if (draft.room != draft.value) lines.add(stringResource(R.string.brand_name_room, draft.room))
            if (draft.roster != draft.value) lines.add(stringResource(R.string.brand_name_roster, draft.roster))
        }
    }
    if (lines.isNotEmpty()) Text(lines.joinToString("\n"))
}
