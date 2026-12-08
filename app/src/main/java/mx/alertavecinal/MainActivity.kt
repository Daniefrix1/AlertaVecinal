package mx.alertavecinal

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import dagger.hilt.android.AndroidEntryPoint
import mx.alertavecinal.data.Photos
import mx.alertavecinal.presentation.AlertaScreen
import mx.alertavecinal.presentation.IncidentViewModel
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val model by viewModels<IncidentViewModel>()
    @Inject lateinit var photos: Photos

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AlertaScreen(model, photos) }
    }
}
