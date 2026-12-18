package app.fader

import android.app.Application
import android.content.Context
import app.fader.update.Updater

class FaderApp : Application() {
    lateinit var controller: FaderController
        private set
    lateinit var updater: Updater
        private set

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        controller = FaderController(this)
        updater = Updater(this)
    }
}

val Context.fader: FaderController
    get() = (applicationContext as FaderApp).controller

val Context.updater: Updater
    get() = (applicationContext as FaderApp).updater
