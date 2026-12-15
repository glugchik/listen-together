package io.github.glugchik.listentogether.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.poster.PosterFormat
import io.github.glugchik.listentogether.poster.PosterRenderer
import io.github.glugchik.listentogether.poster.PosterStyle
import io.github.glugchik.listentogether.room.QueueItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Постер «строчки из песни»: выбираете до 6 строк, вид и размер — и отправляете картинку
 * (в сторис, мессенджер) или сохраняете в галерею. Картинка делается на телефоне.
 */
@Composable
fun PosterScreen(vm: RoomViewModel, track: QueueItem, lines: List<String>, firstSelected: Int, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember {
        val start = firstSelected.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        mutableStateOf((start until (start + 2).coerceAtMost(lines.size)).toSet())
    }
    var style by remember { mutableStateOf(PosterStyle.DARK) }
    var format by remember { mutableStateOf(PosterFormat.STORY) }
    var art by remember { mutableStateOf<Bitmap?>(null) }
    var artLoaded by remember { mutableStateOf(false) }
    var poster by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(track.trackId) {
        art = runCatching { vm.posterArtwork(track.trackId) }.getOrNull()
        artLoaded = true
    }
    LaunchedEffect(artLoaded, art, selected, style, format) {
        if (!artLoaded) return@LaunchedEffect
        val chosen = selected.sorted().map { lines[it] }
        poster = withContext(Dispatchers.Default) {
            PosterRenderer.render(art, track.title, track.artist, chosen, style, format)
        }
    }

    Box(Modifier.fillMaxSize().background(scheme.background)) {
        Column(Modifier.safeDrawingPadding().fillMaxSize()) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.size(56.dp)) { Icon(painterResource(R.drawable.ic_arrow_back), "Назад") }
                Text("Постер", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            // Предпросмотр
            Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                val p = poster
                if (p == null) CircularProgressIndicator()
                else Image(
                    p.asImageBitmap(), "Предпросмотр постера",
                    Modifier.fillMaxHeight().aspectRatio(p.width.toFloat() / p.height).clip(RoundedCornerShape(16.dp)),
                )
            }
            Row(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PosterStyle.entries.forEach { s -> FilterChip(selected = style == s, onClick = { style = s }, label = { Text(s.title) }) }
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PosterFormat.entries.forEach { f -> FilterChip(selected = format == f, onClick = { format = f }, label = { Text(f.title) }) }
            }
            Text(
                "Строки (до ${PosterRenderer.MAX_LINES}): выбрано ${selected.size}",
                style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            LazyColumn(Modifier.fillMaxWidth().height(190.dp).padding(horizontal = 8.dp)) {
                itemsIndexed(lines) { i, line ->
                    val on = i in selected
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            selected = if (on) selected - i else if (selected.size < PosterRenderer.MAX_LINES) selected + i else selected
                        }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.padding(horizontal = 8.dp))
                        // Только как обычный текст.
                        Text(line, style = MaterialTheme.typography.bodyLarge, color = if (on) scheme.onSurface else scheme.onSurfaceVariant)
                    }
                }
            }
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        val p = poster ?: return@Button
                        busy = true
                        scope.launch {
                            val ok = runCatching { sharePoster(context, p) }.isSuccess
                            busy = false
                            if (!ok) vm.showMessage("Не удалось поделиться постером")
                        }
                    },
                    enabled = poster != null && selected.isNotEmpty() && !busy,
                    modifier = Modifier.weight(1f).height(52.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_share), null, Modifier.size(20.dp))
                    Text("  Поделиться")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    FilledTonalButton(
                        onClick = {
                            val p = poster ?: return@FilledTonalButton
                            busy = true
                            scope.launch {
                                val ok = runCatching { savePoster(context, p, track.title) }.getOrDefault(false)
                                busy = false
                                vm.showMessage(if (ok) "Постер сохранён в галерею (папка Pictures/Unison)" else "Не удалось сохранить постер")
                            }
                        },
                        enabled = poster != null && selected.isNotEmpty() && !busy,
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) { Text("Сохранить") }
                }
            }
        }
    }
}

/** Пишем PNG в личную папку и отдаём выбранному приложению только этот файл (без разрешений на память). */
private suspend fun sharePoster(context: Context, bitmap: Bitmap) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "posters").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // храним только последний постер
        File(dir, "unison-poster-${System.currentTimeMillis()}.png").also { f ->
            f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.posters", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Поделиться постером"))
}

/** Сохранение в галерею через MediaStore: на Android 10+ разрешение на память не нужно. */
private suspend fun savePoster(context: Context, bitmap: Bitmap, title: String): Boolean = withContext(Dispatchers.IO) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext false
    val safe = title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(40).ifEmpty { "song" }
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "Unison - $safe - ${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Unison")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
    try {
        resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: error("no stream")
        values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        true
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        false
    }
}
