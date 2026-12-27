package com.bitchat.android.brand

import android.Manifest
import android.os.Build

/** What Meshmo asks for, by Android version (patch 0058). */
internal object BrandPermissions {
    /** Up to Android 11, Android finds nearby phones only with the location permission and location on. */
    fun bluetoothNeedsLocation(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk < Build.VERSION_CODES.S

    /** Rooms by area: the approximate location is enough, the precise one is declared up to Android 11. */
    fun forRooms(sdk: Int = Build.VERSION.SDK_INT): Array<String> =
        if (bluetoothNeedsLocation(sdk)) {
            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)
        }

    /** Android 12 creates a Wi-Fi hotspot only with the precise location, which is no longer declared there. */
    fun canShareOverWifi(sdk: Int = Build.VERSION.SDK_INT): Boolean =
        sdk !in Build.VERSION_CODES.S..Build.VERSION_CODES.S_V2

    /** Place notes are posted at the building's position, which needs the precise location: up to Android 11. */
    fun canUsePlaceNotes(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk < Build.VERSION_CODES.S
}
