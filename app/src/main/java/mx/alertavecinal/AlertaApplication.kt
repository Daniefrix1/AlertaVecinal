package mx.alertavecinal

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import mx.alertavecinal.presentation.MapDownloads
import org.maplibre.android.MapLibre

@HiltAndroidApp
class AlertaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        MapDownloads.configure()
    }
}
