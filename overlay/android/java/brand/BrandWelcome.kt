package com.bitchat.android.brand

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.bitchat.android.R
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.DataManager

private const val STEP_WELCOME = 0
private const val STEP_TERMS = 1
private const val STEP_NAME = 2
private const val STEP_BLUETOOTH = 3

/**
 * First-launch welcome in 4 steps: what Meshmo is, its terms of use, the name people see, then Bluetooth.
 * Pure UI inside the upstream permission screen: the last button calls the same
 * [onContinue] as upstream, so the onboarding state machine and permission requests are unchanged.
 */
@Composable
fun BrandOnboarding(modifier: Modifier, onContinue: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(STEP_WELCOME) }
    var name by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current

    val draft = remember(name) { BrandNicknameDraft(name) }

    fun confirmName() {
        if (draft.error != null) return
        applyNickname(context, draft.value)
        step = STEP_BLUETOOTH
    }

    BackHandler(enabled = step > 0) { step -= 1 }

    Column(modifier = modifier.padding(24.dp)) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            StepDots(current = step, count = STEP_BLUETOOTH + 1)
            when (step) {
                STEP_WELCOME -> StepContent(
                    title = stringResource(R.string.brand_welcome_title),
                    body = stringResource(R.string.brand_welcome_body),
                    art = { StepImage(R.drawable.passmot_illustration_mains_transmission) },
                )
                STEP_TERMS -> BrandTermsText()
                STEP_NAME -> {
                    StepContent(
                        title = stringResource(R.string.brand_name_title),
                        body = stringResource(R.string.brand_name_body),
                        art = { NameNote(name = if (draft.error == null) name else "", placeholder = stringResource(R.string.brand_name_placeholder)) },
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        isError = draft.error != null,
                        supportingText = { BrandNicknameFeedback(draft) },
                        label = { Text(stringResource(R.string.brand_name_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { confirmName() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                else -> {
                    StepContent(
                        title = stringResource(R.string.brand_bluetooth_title),
                        body = stringResource(
                            if (BrandPermissions.bluetoothNeedsLocation()) R.string.brand_bluetooth_body
                            else R.string.brand_bluetooth_body_no_location
                        ),
                        art = { StepImage(R.drawable.passmot_illustration_main_accueillir) },
                    )
                    Text(
                        text = stringResource(R.string.brand_bluetooth_details),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        if (step == STEP_TERMS) {
            BrandTermsReadButton()
            Spacer(Modifier.height(12.dp))
        }
        OnboardingButton(step, enabled = step != STEP_NAME || draft.error == null) {
            when (step) {
                STEP_WELCOME -> step = STEP_TERMS
                STEP_TERMS -> {
                    BrandTerms.accept(context)
                    step = STEP_NAME
                }
                STEP_NAME -> confirmName()
                else -> onContinue()
            }
        }
        if (step == STEP_NAME) {
            val language = LocalConfiguration.current.locales[0].language
            TextButton(
                onClick = { name = BrandNicknames.random(language, current = name) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Icon(Icons.Outlined.Casino, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.brand_name_random), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun OnboardingButton(step: Int, enabled: Boolean, onNext: () -> Unit) {
    BrandWideButton(
        text = stringResource(
            when (step) {
                STEP_WELCOME -> R.string.brand_welcome_action
                STEP_TERMS -> R.string.brand_terms_accept
                STEP_NAME -> R.string.brand_name_action
                else -> R.string.brand_bluetooth_action
            }
        ),
        enabled = enabled,
        onClick = onNext,
    )
}

/** The main button of a welcome screen, across its whole width. */
@Composable
internal fun BrandWideButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp),
        shape = RoundedCornerShape(26.dp),
    ) {
        Text(text = text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun StepContent(title: String, body: String, art: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        art()
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge.copy(fontSize = 30.sp, lineHeight = 36.sp),
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
}

@Composable
internal fun StepImage(image: Int) {
    Image(
        painter = painterResource(image),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 220.dp),
    )
}

// Where the blank note sits in passmot_illustration_choix_du_nom, as fractions of the image.
private const val NOTE_LEFT = 0.175f
private const val NOTE_TOP = 0.21f
private const val NOTE_WIDTH = 0.49f
private const val NOTE_HEIGHT = 0.41f
/** The name keeps a margin inside the note: it may fill this share of its width and height. */
private const val NOTE_TEXT_SHARE = 0.9f
/** Largest and smallest handwriting, as shares of the note's width. */
private const val NOTE_LARGEST_TEXT = 0.36f
private const val NOTE_SMALLEST_TEXT = 0.11f
/** A name that had to shrink below this share of the largest size is tried on two lines. */
private const val NOTE_WRAP_BELOW = 0.65f
private const val NOTE_LINE_HEIGHT = 1.05f

/**
 * The hand holding a blank note, with the nickname handwritten on it as it is typed.
 * A long name shrinks, then goes onto two lines rather than becoming too small to read.
 */
@Composable
private fun NameNote(name: String, placeholder: String) {
    val text = name.trim().ifEmpty { placeholder }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            // The ivory note needs a tinted backdrop to stand out from the ivory screen.
            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(20.dp))
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .heightIn(max = 196.dp)
                .aspectRatio(1.5f),
        ) {
            Image(
                painter = painterResource(R.drawable.passmot_illustration_choix_du_nom),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            val noteWidth = maxWidth * NOTE_WIDTH
            val noteHeight = maxHeight * NOTE_HEIGHT
            val fit = rememberNoteFit(text, noteWidth, noteHeight)
            Box(
                modifier = Modifier
                    .offset(x = maxWidth * NOTE_LEFT, y = maxHeight * NOTE_TOP)
                    .size(noteWidth, noteHeight)
                    .clearAndSetSemantics { },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = text,
                    style = NoteStyle.copy(fontSize = fit.fontSize, lineHeight = fit.fontSize * NOTE_LINE_HEIGHT),
                    color = if (name.isBlank()) BrandPalette.Forest.copy(alpha = 0.3f) else BrandPalette.Forest,
                    textAlign = TextAlign.Center,
                    maxLines = fit.lines,
                    softWrap = fit.lines > 1,
                    modifier = Modifier.rotate(-4f),
                )
            }
        }
    }
}

private val NoteStyle = TextStyle(fontFamily = FontFamily(Font(R.font.brand_caveat_bold, FontWeight.Bold)))

private data class NoteFit(val fontSize: TextUnit, val lines: Int)

@Composable
private fun rememberNoteFit(text: String, width: Dp, height: Dp): NoteFit {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(text, width, height, density) {
        with(density) {
            val maxWidth = (width * NOTE_TEXT_SHARE).roundToPx()
            val maxHeight = (height * NOTE_TEXT_SHARE).roundToPx()
            val largest = (width * NOTE_LARGEST_TEXT).toPx()
            val smallest = (width * NOTE_SMALLEST_TEXT).toPx()
            fun fits(sizePx: Float, lines: Int): Boolean {
                val style = NoteStyle.copy(fontSize = sizePx.toSp(), lineHeight = (sizePx * NOTE_LINE_HEIGHT).toSp())
                val words = if (lines == 1) listOf(text) else text.split(' ')
                // Every word must fit on its own line, so no word is ever cut in the middle.
                val wordsFit = words.all {
                    !measurer.measure(it, style, softWrap = false, maxLines = 1,
                        constraints = Constraints(maxWidth = maxWidth)).didOverflowWidth
                }
                if (!wordsFit) return false
                val result = measurer.measure(text, style, softWrap = lines > 1, maxLines = lines,
                    constraints = Constraints(maxWidth = maxWidth))
                return !result.hasVisualOverflow && result.size.height <= maxHeight
            }
            var size = largest
            while (size > smallest && !fits(size, 1)) size -= 1f
            if (size < largest * NOTE_WRAP_BELOW && text.contains(' ')) {
                var wrapped = largest
                while (wrapped > smallest && !fits(wrapped, 2)) wrapped -= 1f
                if (wrapped > size) return@remember NoteFit(wrapped.toSp(), 2)
            }
            NoteFit(size.toSp(), 1)
        }
    }
}

@Composable
private fun StepDots(current: Int, count: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { index ->
            Box(
                Modifier
                    .size(if (index == current) 10.dp else 8.dp)
                    .background(
                        color = if (index == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        shape = CircleShape,
                    )
            )
        }
    }
}

/**
 * Saves the chosen name through the live ChatViewModel when it exists, so the header and the
 * next announce use it; otherwise only persists it for the next launch. Blank keeps the default.
 */
private fun applyNickname(context: Context, raw: String) {
    val name = raw.trim()
    if (name.isEmpty()) return
    var base = context
    while (base !is ComponentActivity && base is ContextWrapper) base = base.baseContext
    val activity = base as? ComponentActivity
    val existing = activity?.let {
        runCatching {
            ViewModelProvider(it.viewModelStore, object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    throw IllegalStateException("ChatViewModel not created yet")
            })[ChatViewModel::class.java]
        }.getOrNull()
    }
    if (existing != null) existing.setNickname(name) else DataManager(context).saveNickname(name)
}
