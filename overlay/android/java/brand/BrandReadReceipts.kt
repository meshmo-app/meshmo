package com.bitchat.android.brand

import android.content.Context
import com.bitchat.android.model.DeliveryStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether people learn that I read their messages. It goes both ways: when it is off, I no longer
 * see that they read mine either. "Delivered" stays in both cases, and a panic wipe keeps the choice.
 */
object BrandReadReceipts {
    private const val PREFS = "meshmo_read_receipts"
    private const val KEY = "on"
    private var state: MutableStateFlow<Boolean>? = null

    fun flow(context: Context): StateFlow<Boolean> = mutable(context)

    fun isOn(context: Context): Boolean = mutable(context).value

    fun set(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY, on).apply()
        mutable(context).value = on
    }

    /** The status to show for one of my messages. */
    fun shown(status: DeliveryStatus, receiptsOn: Boolean): DeliveryStatus =
        if (!receiptsOn && status is DeliveryStatus.Read) DeliveryStatus.Delivered(status.by, status.at) else status

    @Synchronized
    private fun mutable(context: Context): MutableStateFlow<Boolean> = state
        ?: MutableStateFlow(prefs(context).getBoolean(KEY, true)).also { state = it }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
