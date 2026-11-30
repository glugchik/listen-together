package io.github.glugchik.listentogether.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.ui.theme.ListenTogetherTheme

class MainActivity : ComponentActivity() {
    private val viewModel: RoomViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val colors by viewModel.artworkColors.collectAsStateWithLifecycle()
            // Цвета всего приложения берутся из обложки текущего трека.
            ListenTogetherTheme(artwork = colors) {
                App(viewModel)
            }
        }
    }
}
