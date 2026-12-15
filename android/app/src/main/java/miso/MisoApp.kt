package miso

import android.app.Application

class MisoApp : Application() {
    lateinit var controller: MisoController
        private set

    override fun onCreate() {
        super.onCreate()
        controller = MisoController(this)
    }
}
