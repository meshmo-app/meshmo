package com.bitchat.android.brand

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.bitchat.android.geohash.ChannelID
import kotlinx.coroutines.flow.MutableStateFlow

/** Whether home covers the room, for code outside ChatScreen, which owns that choice. */
object BrandHomeState {
    var isShown by mutableStateOf(true)
        internal set

    /** Kept until ChatScreen takes it: a notification can ask before the first screen is drawn. */
    internal val roomRequested = MutableStateFlow(false)

    /** Shows the room just selected (a notification, a channel of the people sheet). */
    fun openRoom() {
        MeshmoRoomChat.close()
        roomRequested.value = true
    }

    /**
     * The room whose people the people sheet lists: from home, always the phones in Bluetooth
     * range, whatever room was open last.
     */
    fun peopleChannel(selected: ChannelID?): ChannelID? = if (isShown) ChannelID.Mesh else selected
}

/** ChatScreen's side of [BrandHomeState]. */
@Composable
fun BrandHomeEffect(shown: Boolean, onOpenRoom: () -> Unit) {
    val openRoom by rememberUpdatedState(onOpenRoom)
    SideEffect { BrandHomeState.isShown = shown }
    LaunchedEffect(Unit) {
        BrandHomeState.roomRequested.collect { requested ->
            if (requested) {
                BrandHomeState.roomRequested.value = false
                openRoom()
            }
        }
    }
}
