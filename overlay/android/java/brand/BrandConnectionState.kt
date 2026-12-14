package com.bitchat.android.brand

/** Sender of the lines upstream writes itself (joins, errors): they are not anyone's messages. */
internal const val UPSTREAM_SYSTEM_SENDER = "system"
/** Noise session states as upstream names them. */
internal const val NOISE_SESSION_ESTABLISHED = "established"
private const val NOISE_SESSION_HANDSHAKING = "handshaking"

/** Display state only: it never starts a transport or infers message delivery. */
enum class BrandRadioState { UNAVAILABLE, DENIED, OFF, LOCATION_OFF, STARTING, READY, PEERS }

internal fun brandRadioState(
    available: Boolean,
    authorized: Boolean,
    enabled: Boolean?,
    locationEnabled: Boolean,
    peers: Int,
): BrandRadioState = when {
    !available -> BrandRadioState.UNAVAILABLE
    !authorized -> BrandRadioState.DENIED
    enabled == null -> BrandRadioState.STARTING
    !enabled -> BrandRadioState.OFF
    !locationEnabled -> BrandRadioState.LOCATION_OFF
    peers > 0 -> BrandRadioState.PEERS
    else -> BrandRadioState.READY
}

internal enum class BrandPrivateStatus { OFFLINE, ENCRYPTED_OFFLINE, INTERNET, SECURED, CONNECTING, NEARBY }

internal fun brandPrivateStatus(session: String?, nearby: Boolean, internet: Boolean): BrandPrivateStatus = when {
    internet -> BrandPrivateStatus.INTERNET
    !nearby -> if (session == NOISE_SESSION_ESTABLISHED) BrandPrivateStatus.ENCRYPTED_OFFLINE else BrandPrivateStatus.OFFLINE
    session == NOISE_SESSION_ESTABLISHED -> BrandPrivateStatus.SECURED
    session == NOISE_SESSION_HANDSHAKING -> BrandPrivateStatus.CONNECTING
    else -> BrandPrivateStatus.NEARBY
}
