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
        prefetchScanner()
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
        // Кнопки виджета «Мой QR» и «Сканер».
        when (intent?.action) {
            ACTION_SHOW_QR -> viewModel.requestMyQr()
            ACTION_SCAN_QR -> startQrScan()
        }
        // Ссылка-приглашение в комнату или ссылка на песню: строгая проверка в InviteLinks / SongLinks.
        if (intent?.action == Intent.ACTION_VIEW) {
            val data = intent.dataString
            val code = io.github.glugchik.listentogether.room.InviteLinks.parse(data)
            if (code != null) viewModel.openInvite(code)
            else io.github.glugchik.listentogether.sources.SongLinks.parse(data)?.let(viewModel::openSongLink)
        }
    }

    /**
     * Сканер QR из сервисов Google: камеру открывают они, нашему приложению разрешение CAMERA не нужно.
     * Принимаем только ссылку-приглашение Unison (строгая проверка в InviteLinks).
     */
    fun startQrScan() {
        // Любая ошибка внутри сканера Google — сообщение, а не падение приложения.
        val started = runCatching {
            val options = com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE)
                .build()
            com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(this, options).startScan()
                .addOnSuccessListener { barcode ->
                    val code = io.github.glugchik.listentogether.room.InviteLinks.parse(barcode.rawValue)
                    if (code != null) viewModel.openInvite(code) else viewModel.showMessage("Это не QR-код комнаты Unison")
                }
                .addOnFailureListener { e ->
                    val loading = (e as? com.google.mlkit.common.MlKitException)?.errorCode == com.google.mlkit.common.MlKitException.UNAVAILABLE
                    viewModel.showMessage(
                        if (loading) "Сканер ещё загружается из сервисов Google — попробуйте через минуту"
                        else "Сканер не открылся. Можно навести обычную камеру на QR друга",
                    )
                    if (loading) prefetchScanner()
                }
        }
        if (started.isFailure) viewModel.showMessage("Сканер недоступен на этом телефоне. Можно навести обычную камеру на QR друга")
    }

    /** Заранее скачать модуль сканера (один раз, тихо), чтобы он открывался с первого нажатия. */
    private fun prefetchScanner() {
        runCatching {
            val request = com.google.android.gms.common.moduleinstall.ModuleInstallRequest.newBuilder()
                .addApi(com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(this))
                .build()
            com.google.android.gms.common.moduleinstall.ModuleInstall.getClient(this).installModules(request)
        }
    }

    companion object {
        const val ACTION_SHOW_QR = "io.github.glugchik.listentogether.SHOW_QR"
        const val ACTION_SCAN_QR = "io.github.glugchik.listentogether.SCAN_QR"
    }
}
