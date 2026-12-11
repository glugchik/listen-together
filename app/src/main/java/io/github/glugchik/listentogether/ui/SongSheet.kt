package io.github.glugchik.listentogether.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.library.SavedTrack
import io.github.glugchik.listentogether.sources.SearchResult
import io.github.glugchik.listentogether.sources.ShareLinks
import io.github.glugchik.listentogether.sources.SharedLink
import io.github.glugchik.listentogether.sources.SongLinks
import io.github.glugchik.listentogether.ui.components.ArtworkImage

/** Песня для меню: из библиотеки (уже знаем trackId) или из поиска (trackId узнаем, когда понадобится). */
sealed interface SongTarget {
    val title: String
    val artist: String?

    data class Saved(val track: SavedTrack) : SongTarget {
        override val title get() = track.title
        override val artist get() = track.artist
    }

    data class Result(val result: SearchResult) : SongTarget {
        override val title get() = result.title
        override val artist get() = result.artist
    }
}

/** Дополнительный пункт меню (например, «Выше» / «Ниже» в плейлисте). */
data class SongAction(val label: String, val icon: Int, val run: () -> Unit)

/**
 * Одно меню песни для всего приложения — выезжает снизу, с обложкой.
 * Открывается по «⋮» и долгим нажатием на песню.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongSheet(
    vm: RoomViewModel,
    target: SongTarget,
    onDismiss: () -> Unit,
    removeLabel: String? = null,
    onRemove: (() -> Unit)? = null,
    extra: List<SongAction> = emptyList(),
) {
    val context = LocalContext.current
    val lib by vm.library.collectAsStateWithLifecycle()
    var playlistFor by remember { mutableStateOf<SavedTrack?>(null) }
    val scheme = MaterialTheme.colorScheme
    val saved = (target as? SongTarget.Saved)?.track
    val result = (target as? SongTarget.Result)?.result
    val artwork = saved?.let { it.artworkUrl ?: vm.artworkFor(it.trackId) } ?: result?.thumbnailUrl
    val isFav = saved != null && lib.favorites.any { it.trackId == saved.trackId }
    // Ссылка Unison: с приложением откроет песню, без него — страницу с обложкой и «Слушать на YouTube/SoundCloud».
    fun share(link: String?) {
        if (link == null) { vm.showMessage("Не удалось сделать ссылку на эту песню"); return }
        val text = (target.artist?.let { "${target.title} — $it" } ?: target.title) + "\n" + link
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, "Поделиться песней"))
    }

    if (playlistFor != null) {
        AddToPlaylistDialog(vm, playlistFor!!, onDismiss = { playlistFor = null; onDismiss() })
        return
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                ArtworkImage(artwork, vm.imageLoader, size = 56.dp, corner = 12.dp)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    // Только как обычный текст.
                    Text(target.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    target.artist?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1) }
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Item(R.drawable.ic_skip_next, "Играть следующей") {
                onDismiss(); if (saved != null) vm.playNextSaved(saved) else result?.let { vm.enqueueResult(it, next = true) }
            }
            Item(R.drawable.ic_queue_music, "Добавить в очередь") {
                onDismiss(); if (saved != null) vm.enqueueSaved(saved) else result?.let { vm.enqueueResult(it, next = false) }
            }
            Item(if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border, if (isFav) "Убрать из любимых" else "В любимые") {
                onDismiss(); if (saved != null) vm.toggleFavorite(saved) else result?.let(vm::favoriteResult)
            }
            Item(R.drawable.ic_playlist_add, "В плейлист…") {
                if (saved != null) playlistFor = saved else result?.let { r -> vm.savedFromResult(r) { playlistFor = it } }
            }
            if (target.artist != null) {
                Item(R.drawable.ic_people, "К исполнителю") {
                    onDismiss()
                    if (saved != null) vm.openArtistOf(saved.trackId, saved.artist) else result?.let(vm::openArtistOfResult)
                }
            }
            Item(R.drawable.ic_share, "Поделиться песней") {
                onDismiss()
                val ytFromResult = (result?.let { ShareLinks.parse(it.url) } as? SharedLink.YouTube)?.let { "yt:${it.videoId}" }
                when {
                    saved != null -> share(SongLinks.linkFor(saved.trackId, saved.title, saved.artist, saved.artworkUrl ?: vm.artworkFor(saved.trackId)))
                    ytFromResult != null -> share(SongLinks.linkFor(ytFromResult, result!!.title, result.artist))
                    // SoundCloud из поиска: сначала узнаём id трека (один запрос).
                    result != null -> vm.savedFromResult(result) { s -> share(SongLinks.linkFor(s.trackId, s.title, s.artist, s.artworkUrl, result.url)) }
                }
            }
            extra.forEach { a -> Item(a.icon, a.label) { onDismiss(); a.run() } }
            if (removeLabel != null && onRemove != null) {
                Item(R.drawable.ic_delete, removeLabel, danger = true) { onDismiss(); onRemove() }
            }
        }
    }
}

@Composable
private fun Item(icon: Int, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Surface(onClick = onClick, color = androidx.compose.ui.graphics.Color.Transparent, shape = RoundedCornerShape(0.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 24.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = color)
            Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
        }
    }
}

