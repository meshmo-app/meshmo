package com.bitchat.android.brand

/**
 * Fixed LoRa settings for RNode radios, Europe 869.525 MHz (sub-band with a 10 % duty
 * cycle). Not user-editable. Keys are the Reticulum RNodeInterface configuration names.
 */
object MeshmoRadioProfile {
    const val FREQUENCY_HZ = 869_525_000L
    const val BANDWIDTH_HZ = 250_000L
    const val SPREADING_FACTOR = 11
    const val CODING_RATE = 5
    const val TX_POWER_DBM = 22
    /** Hard ceiling, checked again in meshmo_rnode.py. */
    const val MAX_TX_POWER_DBM = 22
    /** Percent of airtime over the long (1 h) and short (15 s) windows. */
    const val AIRTIME_LIMIT_LONG = 10.0
    const val AIRTIME_LIMIT_SHORT = 25.0

    /** Announces cost airtime on LoRa: keep them rare. */
    const val ANNOUNCE_INTERVAL_SECONDS = 900

    fun asConfig(): Map<String, Any> {
        check(TX_POWER_DBM in 0..MAX_TX_POWER_DBM) { "Transmit power above $MAX_TX_POWER_DBM dBm" }
        return linkedMapOf(
            "frequency" to FREQUENCY_HZ,
            "bandwidth" to BANDWIDTH_HZ,
            "txpower" to TX_POWER_DBM,
            "spreadingfactor" to SPREADING_FACTOR,
            "codingrate" to CODING_RATE,
            "airtime_limit_long" to AIRTIME_LIMIT_LONG,
            "airtime_limit_short" to AIRTIME_LIMIT_SHORT
        )
    }
}
