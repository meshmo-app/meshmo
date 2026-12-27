package com.bitchat.android.brand

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitchat.android.R
import java.util.Locale

/** Meshmo's website, in the phone's language. */
internal object BrandSite {
    private const val SITE = "https://meshmo.app"
    private val french: Boolean get() = Locale.getDefault().language == "fr"
    val help: String get() = SITE + if (french) "/aide/" else "/en/help/"
    val terms: String get() = SITE + if (french) "/conditions/" else "/en/terms/"
}

/** Which version of the terms of use the person accepted, in a preferences file of Meshmo's own. */
object BrandTerms {
    /** Raise it when the terms change enough to ask everyone again. */
    internal const val VERSION = 1
    private const val ACCEPTED_VERSION = "accepted_version"

    private fun preferences(context: Context): SharedPreferences =
        context.getSharedPreferences("meshmo_terms", Context.MODE_PRIVATE)

    fun isAccepted(context: Context): Boolean =
        BrandDemo.active || preferences(context).getInt(ACCEPTED_VERSION, 0) >= VERSION

    fun accept(context: Context) {
        preferences(context).edit().putInt(ACCEPTED_VERSION, VERSION).apply()
    }
}

/**
 * The terms of use, over the whole app, for a person who installed Meshmo before the app asked
 * for them. True while they wait for an answer: the caller then draws nothing else.
 */
@Composable
fun brandTermsGate(): Boolean {
    val context = LocalContext.current
    var accepted by remember { mutableStateOf(BrandTerms.isAccepted(context)) }
    if (accepted) return false
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .padding(24.dp),
    ) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) { BrandTermsText() }
        Spacer(Modifier.height(16.dp))
        BrandTermsReadButton()
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                BrandTerms.accept(context)
                accepted = true
            },
            shape = RoundedCornerShape(26.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
        ) {
            Text(stringResource(R.string.brand_terms_accept), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    return true
}

@Composable
internal fun BrandTermsText() {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = stringResource(R.string.brand_settings_terms),
            style = MaterialTheme.typography.headlineLarge.copy(fontSize = 30.sp, lineHeight = 36.sp),
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.brand_terms_once),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Opens the terms on the website. Without a browser, the tap does nothing. */
@Composable
internal fun BrandTermsReadButton() {
    val uriHandler = LocalUriHandler.current
    OutlinedButton(
        onClick = { runCatching { uriHandler.openUri(BrandSite.terms) } },
        shape = RoundedCornerShape(26.dp),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp),
    ) {
        Text(stringResource(R.string.brand_terms_read), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}
