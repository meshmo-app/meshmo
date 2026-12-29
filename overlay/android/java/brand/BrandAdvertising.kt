package com.bitchat.android.brand

import com.bitchat.android.mesh.PowerManager.PowerMode

/**
 * Whether a change of power mode restarts the Bluetooth advertising.
 *
 * A restart gives this phone a new random address. Phones already connected take it for another
 * device, connect again, and Android then drops everything that arrives on their 1st connection.
 * Opening the camera is enough to cause it. While a phone is connected, only a stronger mode is
 * worth it, because it makes this phone easier to find. A weaker one waits for the last one to
 * leave.
 */
object BrandAdvertising {
    /** [running] is the mode the advertising started with, null when it is stopped. */
    fun shouldRestart(running: PowerMode?, wanted: PowerMode, connected: Boolean): Boolean = when {
        running == null -> true
        running == wanted -> false
        // PowerMode goes from the strongest to the weakest.
        else -> !connected || wanted < running
    }
}
