package io.github.apprevival.ledhat.ble

import android.content.Context

/** One connection for the whole app, shared by the screen and the lock service. */
object HatHolder {
    @Volatile private var instance: HatConnection? = null

    fun get(context: Context): HatConnection =
        instance ?: synchronized(this) {
            instance ?: HatConnection(context.applicationContext).also { instance = it }
        }
}
