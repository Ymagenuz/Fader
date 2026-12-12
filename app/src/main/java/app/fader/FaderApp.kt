package app.fader

import android.app.Application
import android.content.Context

class FaderApp : Application() {
    lateinit var controller: FaderController
        private set

    override fun onCreate() {
        super.onCreate()
        controller = FaderController(this)
    }
}

val Context.fader: FaderController
    get() = (applicationContext as FaderApp).controller
