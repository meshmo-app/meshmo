package com.bitchat.android.brand

/** Sender of the lines upstream writes itself (joins, errors): they are not anyone's messages. */
internal const val UPSTREAM_SYSTEM_SENDER = "system"
/** Noise session states as upstream names them. */
internal const val NOISE_SESSION_ESTABLISHED = "established"
private const val NOISE_SESSION_HANDSHAKING = "handshaking"

internal enum class BrandPrivateStatus { OFFLINE, ENCRYPTED_OFFLINE, INTERNET, SECURED, CONNECTING, NEARBY }

internal fun brandPrivateStatus(session: String?, nearby: Boolean, internet: Boolean): BrandPrivateStatus = when {
    internet -> BrandPrivateStatus.INTERNET
    !nearby -> if (session == NOISE_SESSION_ESTABLISHED) BrandPrivateStatus.ENCRYPTED_OFFLINE else BrandPrivateStatus.OFFLINE
    session == NOISE_SESSION_ESTABLISHED -> BrandPrivateStatus.SECURED
    session == NOISE_SESSION_HANDSHAKING -> BrandPrivateStatus.CONNECTING
    else -> BrandPrivateStatus.NEARBY
}
