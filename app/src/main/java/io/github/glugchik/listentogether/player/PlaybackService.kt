package io.github.glugchik.listentogether.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import io.github.glugchik.listentogether.session
import io.github.glugchik.listentogether.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Фоновый сервис: пока вы в комнате, музыка играет даже со свёрнутым приложением и выключенным экраном.
 * Показывает уведомление с обложкой и кнопками (его рисует Media3).
 */
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val app = session
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        mediaSession = MediaSession.Builder(this, RoomControlledPlayer(app.player.exoPlayer, app))
            .setSessionActivity(openApp)
            .setCallback(TrustedControllersOnly())
            .build()
            // Регистрируем сессию сразу: тогда Media3 сам покажет уведомление и включит фоновый режим.
            .also(::addSession)

        // Вышли из комнаты и своя очередь пуста — сервис больше не нужен.
        scope.launch {
            app.playbackActive.dropWhile { !it }.first { !it }
            stopSelf()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    /** Приложение смахнули из недавних: если музыка не играет — выходим из комнаты и закрываемся. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            if (session.inRoom) session.client.leave() else session.stopLocal()
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        // Плеер не освобождаем — он общий и живёт в AppSession.
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    /**
     * Управлять плеером могут только само приложение и доверенные системные компоненты
     * (шторка, экран блокировки, Bluetooth). Посторонние приложения — нет.
     */
    private inner class TrustedControllersOnly : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            if (controller.isTrusted || controller.packageName == packageName) {
                super.onConnect(session, controller)
            } else {
                MediaSession.ConnectionResult.reject()
            }
    }
}
