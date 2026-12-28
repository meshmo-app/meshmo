package com.bitchat.android.brand.demo

import android.content.res.Configuration as AndroidConfiguration
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.bitchat.android.brand.BrandDemo
import com.bitchat.android.mesh.PowerManager
import com.bitchat.android.service.MeshServiceHolder
import com.bitchat.android.ui.ChatScreen
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.OrientationAwareActivity
import com.bitchat.android.ui.theme.BitchatTheme
import java.util.Locale

/**
 * Debug builds only: the app's screens filled with the fictional content of
 * [BrandDemoScript], for store screenshots. Declared in the debug manifest in the ":demo"
 * process, where the Application starts no transport ([BrandDemo]). The chat screens get
 * [BrandDemoMesh], which sends nothing; the Bluetooth service object exists only because the
 * view model's constructor needs one, and it is never started.
 *
 * adb shell am start -n app.meshmo/com.bitchat.android.brand.demo.BrandDemoActivity
 * With `--ez requests true`, two people outside the contacts have written by antenna.
 * With `--es locale fr-FR`, the demo process alone uses that language; the phone keeps its own.
 */
class BrandDemoActivity : OrientationAwareActivity() {
    private val script by lazy { BrandDemoScript.build(resources.configuration.locales[0].language) }

    private val chatViewModel: ChatViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return ChatViewModel(
                    application,
                    MeshServiceHolder.getOrCreate(applicationContext),
                    BrandDemoMesh(script.people),
                ) as T
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (BrandDemo.active) intent.getStringExtra("locale")?.let(::useLocale)
        super.onCreate(savedInstanceState)
        if (!BrandDemo.active) {
            // Only the demo process may show demo state.
            finish()
            return
        }
        enableEdgeToEdge()
        // androidx.startup, which drives the process lifecycle, runs only in the main process.
        // Tell the power policy about this activity instead, so peer state refreshes in the foreground.
        lifecycle.addObserver(PowerManager.getInstance(applicationContext))
        // Nor does WorkManager start here, and the settings' share section asks for it.
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(applicationContext, Configuration.Builder().build())
        }
        BrandDemoSeeder.seed(chatViewModel, script)
        if (intent.getBooleanExtra("requests", false)) BrandDemoSeeder.seedRequests(script.requests)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!chatViewModel.handleBackPressed()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        setContent {
            BitchatTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = MaterialTheme.colorScheme.background,
                ) { _ ->
                    // As in MainActivity: the chat screen handles its own insets.
                    ChatScreen(viewModel = chatViewModel)
                }
            }
        }
    }

    /** Texts come from the activity and, through BrandText, from the application: both change. */
    @Suppress("DEPRECATION")
    private fun useLocale(tag: String) {
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        listOf(resources, applicationContext.resources).forEach { target ->
            val configuration = AndroidConfiguration(target.configuration).apply { setLocale(locale) }
            target.updateConfiguration(configuration, target.displayMetrics)
        }
    }
}
