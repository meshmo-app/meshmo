package com.bitchat.android.brand

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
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

/** Which version of the rules the person accepted, in a preferences file of Meshmo's own. */
object BrandTerms {
    /** Raise it when the rules change enough to ask everyone again. */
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
 * The rules, over the whole app, for a person who installed Meshmo before they existed. True
 * while they wait for an answer: the caller then draws nothing else.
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
        ) { BrandRules() }
        Spacer(Modifier.height(16.dp))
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
            Text(stringResource(R.string.brand_rules_accept), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    return true
}

/** The 3 rules and the link to the full terms. */
@Composable
internal fun BrandRules() {
    val uriHandler = LocalUriHandler.current
    Column {
        Text(
            text = stringResource(R.string.brand_rules_title),
            style = MaterialTheme.typography.headlineLarge.copy(fontSize = 30.sp, lineHeight = 36.sp),
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier
                .padding(bottom = 14.dp)
                .semantics { heading() },
        )
        Rule(Icons.Outlined.FavoriteBorder, stringResource(R.string.brand_rules_respect), stringResource(R.string.brand_rules_respect_body))
        Rule(Icons.Outlined.Shield, stringResource(R.string.brand_rules_legal), stringResource(R.string.brand_rules_legal_body))
        Rule(Icons.Outlined.Flag, stringResource(R.string.brand_rules_report), stringResource(R.string.brand_rules_report_body))
        Text(
            text = stringResource(R.string.brand_rules_terms),
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier
                .clickable(role = Role.Button) { runCatching { uriHandler.openUri(BrandSite.terms) } }
                .heightIn(min = 48.dp)
                .wrapContentHeight(Alignment.CenterVertically),
        )
    }
}

@Composable
private fun Rule(icon: ImageVector, title: String, body: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .padding(vertical = 14.dp)
            .semantics(mergeDescendants = true) { },
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
            Text(text = body, fontSize = 15.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
