package com.bitchat.android.brand

import java.util.UUID
import kotlin.math.roundToInt

/** Display rules of the antenna screens. Pure, so they can be unit tested. */
object MeshmoAntennaRules {
    /** Nordic UART service, which RNode firmware advertises over Bluetooth LE. */
    val UART_SERVICE: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    private const val NAME_PREFIX = "RNode"
    /** At or above this signal strength the radio is within arm's reach. */
    const val NEAR_RSSI_DBM = -65
    /** How long "searching" is shown before the antenna counts as out of range. */
    const val SEARCH_GRACE_MS = 45_000L

    enum class Proximity { NEAR, FAR }
    enum class LinkState { LINKED, SEARCHING, OUT_OF_RANGE, BLUETOOTH_UNAVAILABLE }

    /**
     * True for an advertisement that can be an RNode: its name, or its UART service while the
     * name is still unknown. Sensors such as Ruuvi tags advertise the same service.
     */
    fun isAntenna(name: String?, services: Collection<UUID>): Boolean =
        name?.trim()?.startsWith(NAME_PREFIX) == true || (UART_SERVICE in services && !isOtherDevice(name))

    /** True once a device has given a name that is not an RNode's. */
    fun isOtherDevice(name: String?): Boolean =
        !name.isNullOrBlank() && !name.trim().startsWith(NAME_PREFIX)

    fun proximity(rssi: Int): Proximity = if (rssi >= NEAR_RSSI_DBM) Proximity.NEAR else Proximity.FAR

    /** The name to show for a found or linked antenna; never blank. */
    fun displayName(name: String?, address: String): String =
        name?.trim()?.takeIf { it.isNotEmpty() } ?: "$NAME_PREFIX ${address.takeLast(5).replace(":", "")}"

    /**
     * State line of the linked antenna. [searchingMs] is how long the radio has been
     * neither online nor unavailable.
     */
    fun linkState(radio: MeshmoLxmf.Radio, searchingMs: Long): LinkState = when (radio) {
        MeshmoLxmf.Radio.ONLINE -> LinkState.LINKED
        MeshmoLxmf.Radio.UNAVAILABLE -> LinkState.BLUETOOTH_UNAVAILABLE
        MeshmoLxmf.Radio.CONNECTING, MeshmoLxmf.Radio.CONFIGURING, MeshmoLxmf.Radio.NONE ->
            if (searchingMs < SEARCH_GRACE_MS) LinkState.SEARCHING else LinkState.OUT_OF_RANGE
    }

    /** Whole percent of airtime used, between 0 and 100. */
    fun airtimePercent(percent: Double): Int = if (percent.isNaN()) 0 else percent.roundToInt().coerceIn(0, 100)

    /** Filled share of the airtime gauge, whose full width is the legal [limit]. */
    fun airtimeFraction(percent: Double, limit: Double = MeshmoRadioProfile.AIRTIME_LIMIT_LONG): Float =
        if (percent.isNaN() || limit <= 0.0) 0f else (percent / limit).coerceIn(0.0, 1.0).toFloat()

    /** A battery level the radio really reported, or null. */
    fun battery(reported: Int): Int? = reported.takeIf { it in 0..100 }

    /** An airtime figure the radio really reported, or null. */
    fun airtime(reported: Double): Double? = reported.takeIf { !it.isNaN() && it >= 0.0 }
}
