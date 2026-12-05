package io.github.glugchik.listentogether.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.ui.theme.ListenTogetherTheme

class MainActivity : ComponentActivity() {
    private val viewModel: RoomViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val colors by viewModel.artworkColors.collectAsStateWithLifecycle()
            val room by viewModel.client.room.collectAsStateWithLifecycle()

            // Android 13+: один раз просим разрешение на уведомление с кнопками плеера.
            // Если откажут — музыка всё равно играет, просто без уведомления.
            val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
            val inRoom = room != null
            LaunchedEffect(inRoom) {
                if (inRoom && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            // Цвета всего приложения берутся из обложки текущего трека.
            ListenTogetherTheme(artwork = colors) {
                App(viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** «Поделиться → Unison»: берём только текст, разбор и проверка — в ShareLinks. */
    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            viewModel.handleShare(intent.getStringExtra(Intent.EXTRA_TEXT))
        }
        // Ссылка-приглашение в комнату: берём только код, ссылка строго проверяется в InviteLinks.
        if (intent?.action == Intent.ACTION_VIEW) {
            io.github.glugchik.listentogether.room.InviteLinks.parse(intent.dataString)?.let(viewModel::openInvite)
        }
    }
}
