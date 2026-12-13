package com.bitchat.android.brand

import android.app.Application
import android.os.Build
import com.bitchat.android.BuildConfig
import java.io.File

/**
 * Store screenshot demo, debug builds only (code in app/src/debug, package brand.demo).
 *
 * The demo runs in its own process, declared only in the debug manifest. In that process the
 * app starts no transport (no Bluetooth mesh, Nostr, Tor or LXMF) and reads no antenna
 * choice: the screens show fictional state held in memory. In release builds [active] is
 * the constant false, so every branch that tests it is removed by R8.
 */
object BrandDemo {
    /** Suffix of the demo process name (android:process=":demo" in the debug manifest). */
    const val PROCESS_SUFFIX = ":demo"

    @Volatile private var demoProcess = false

    val active: Boolean get() = BuildConfig.DEBUG && demoProcess

    /** Called first by the Application. True only in the demo process of a debug build. */
    fun enterIfDemoProcess(app: Application): Boolean {
        if (!BuildConfig.DEBUG) return false
        demoProcess = processName(app).endsWith(PROCESS_SUFFIX)
        return demoProcess
    }

    private fun processName(app: Application): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Application.getProcessName()
        else runCatching { File("/proc/self/cmdline").readText().trimEnd('\u0000') }.getOrDefault(app.packageName)
}
