package app.lightsmap

import android.app.Application

class LightsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Auth.load(this)
        Sync.load(this)
        ActiveTour.load(this)
    }
}
