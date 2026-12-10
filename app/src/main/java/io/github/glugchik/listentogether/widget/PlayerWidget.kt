package io.github.glugchik.listentogether.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.widget.RemoteViews
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.glugchik.listentogether.AppSession
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.library.SavedTrack
import io.github.glugchik.listentogether.session
import io.github.glugchik.listentogether.sources.Artwork
import io.github.glugchik.listentogether.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Виджет на рабочем столе. Всё содержимое ставит [PlayerWidgetUpdater]; здесь — только «виджет добавили/удалили». */
class PlayerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = context.session.widgets.refresh()
    override fun onEnabled(context: Context) = context.session.widgets.refresh()
}

/**
 * Нажатия кнопок виджета. Приёмник закрыт для других приложений (exported=false):
 * управлять плеером через него может только сам виджет.
 */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val s = context.session
        val current = s.active.value?.current
        val action = intent.action ?: return
        if (current == null) {
            openApp(context) // ничего не играет — открываем приложение
            return
        }
        when (action) {
            ACTION_PREV -> s.previousTrack()
            ACTION_TOGGLE -> s.togglePlay()
            ACTION_NEXT -> s.next()
            ACTION_FAV -> current?.let { s.library.toggleFavorite(SavedTrack.from(it).copy(artworkUrl = s.artworkFor(it.trackId))) }
        }
    }

    companion object {
        const val ACTION_PREV = "io.github.glugchik.listentogether.widget.PREV"
        const val ACTION_TOGGLE = "io.github.glugchik.listentogether.widget.TOGGLE"
        const val ACTION_NEXT = "io.github.glugchik.listentogether.widget.NEXT"
        const val ACTION_FAV = "io.github.glugchik.listentogether.widget.FAV"

        fun openApp(context: Context) {
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** Обновляет виджет при каждом изменении: что играет, обложка, пауза, сердечко. Ничего не делает по таймеру. */
class PlayerWidgetUpdater(private val app: Context, private val session: AppSession) {
    private val manager = AppWidgetManager.getInstance(app)
    private val component = ComponentName(app, PlayerWidgetProvider::class.java)
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate)
    private var artUrl: String? = null
    private var artBitmap: Bitmap? = null

    private fun ids(): IntArray = runCatching { manager.getAppWidgetIds(component) }.getOrDefault(IntArray(0))

    fun start() {
        scope.launch {
            combine(session.active, session.library.data, session.artworkUrl) { a, lib, art -> Triple(a, lib, art) }
                .distinctUntilChanged()
                .collect { refresh() }
        }
    }

    /** Перерисовать виджет целиком (если он есть на рабочем столе). */
    fun refresh() {
        scope.launch {
            val ids = ids()
            if (ids.isEmpty()) return@launch
            val state = session.active.value
            val cur = state?.current
            val url = session.artworkUrl.value
            if (url != artUrl) {
                artUrl = url
                artBitmap = url?.let { loadArtwork(it) }
            }
            manager.updateAppWidget(ids, build(cur?.title, cur?.artist, state?.isPlaying == true, cur != null && session.library.isFavorite(cur.trackId)))
        }
    }

    private fun build(title: String?, artist: String?, playing: Boolean, favorite: Boolean): RemoteViews {
        val v = RemoteViews(app.packageName, R.layout.widget_player)
        // Только как обычный текст.
        v.setTextViewText(R.id.widget_title, title ?: app.getString(R.string.app_name))
        v.setTextViewText(R.id.widget_artist, if (title == null) app.getString(R.string.widget_idle) else artist.orEmpty())
        artBitmap?.let { v.setImageViewBitmap(R.id.widget_art, it) } ?: v.setImageViewResource(R.id.widget_art, R.mipmap.ic_launcher)
        v.setImageViewResource(R.id.widget_play, if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        v.setImageViewResource(R.id.widget_fav, if (favorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
        v.setInt(R.id.widget_fav, "setColorFilter", if (favorite) 0xFFFF6B3D.toInt() else 0xFFFFFFFF.toInt())
        val open = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        v.setOnClickPendingIntent(R.id.widget_art, open)
        v.setOnClickPendingIntent(R.id.widget_title, open)
        v.setOnClickPendingIntent(R.id.widget_prev, action(WidgetActionReceiver.ACTION_PREV, 1))
        v.setOnClickPendingIntent(R.id.widget_play, action(WidgetActionReceiver.ACTION_TOGGLE, 2))
        v.setOnClickPendingIntent(R.id.widget_next, action(WidgetActionReceiver.ACTION_NEXT, 3))
        v.setOnClickPendingIntent(R.id.widget_fav, action(WidgetActionReceiver.ACTION_FAV, 4))
        // «Мой QR» и «Сканер» открывают приложение — там окно с QR или камера-сканер.
        v.setOnClickPendingIntent(R.id.widget_qr, openWith(MainActivity.ACTION_SHOW_QR, 6))
        v.setOnClickPendingIntent(R.id.widget_scan, openWith(MainActivity.ACTION_SCAN_QR, 7))
        return v
    }

    private fun openWith(name: String, code: Int): PendingIntent =
        PendingIntent.getActivity(app, code, Intent(app, MainActivity::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(name: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(app, code, Intent(app, WidgetActionReceiver::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Обложка для виджета: квадрат со скруглёнными углами (у YouTube убираем чёрные полосы). */
    private suspend fun loadArtwork(url: String): Bitmap? {
        val safe = Artwork.safe(url) ?: return null
        val req = ImageRequest.Builder(app).data(safe).size(220).allowHardware(false).build()
        val res = session.imageLoader.execute(req) as? SuccessResult ?: return null
        return withContext(Dispatchers.Default) {
            var bmp = res.image.toBitmap()
            val scale = Artwork.cropScaleFor(safe)
            if (scale > 1f) {
                val h = (bmp.height / scale).toInt()
                val w = minOf(bmp.width, h)
                bmp = Bitmap.createBitmap(bmp, (bmp.width - w) / 2, (bmp.height - h) / 2, w, h)
            }
            val side = minOf(bmp.width, bmp.height)
            val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            Canvas(out).drawRoundRect(RectF(0f, 0f, side.toFloat(), side.toFloat()), side * 0.16f, side * 0.16f, paint)
            out
        }
    }

}
