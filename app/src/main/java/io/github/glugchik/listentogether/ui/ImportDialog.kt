package io.github.glugchik.listentogether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Импорт плейлиста: вставьте ссылку Spotify или SoundCloud — в библиотеке появится такой же плейлист.
 * Песни Spotify подбираются на YouTube Music (по названию, исполнителю и длительности).
 */
@Composable
fun ImportDialog(vm: RoomViewModel, onOpenPlaylist: (String) -> Unit) {
    val ui by vm.importUi.collectAsStateWithLifecycle()
    val state = ui ?: return
    val clipboard = LocalClipboardManager.current
    val scheme = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = { if (!state.running) vm.closeImport() },
        title = { Text("Импорт плейлиста") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.result == null) {
                    Text(
                        "Ссылка на плейлист или альбом Spotify, плейлист SoundCloud или чьи-то лайки на SoundCloud.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = state.link,
                        onValueChange = vm::setImportLink,
                        enabled = !state.running,
                        placeholder = { Text("https://open.spotify.com/playlist/…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!state.running) {
                        TextButton(onClick = { clipboard.getText()?.text?.let(vm::setImportLink) }) { Text("Вставить из буфера") }
                    }
                }
                state.progress?.let { p ->
                    if (state.running) {
                        // Названия — только как обычный текст.
                        Text("«${p.name}»: ${p.done} из ${p.total}, нашлось ${p.found}", style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { if (p.total == 0) 0f else p.done / p.total.toFloat() }, modifier = Modifier.fillMaxWidth())
                    }
                }
                if (state.running && state.progress == null) {
                    Text("Открываем плейлист…", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                state.result?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                state.error?.let { Text(it, color = scheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            when {
                state.playlistId != null -> TextButton(onClick = { val id = state.playlistId; vm.closeImport(); onOpenPlaylist(id) }) { Text("Открыть плейлист") }
                state.result != null -> TextButton(onClick = vm::closeImport) { Text("Готово") }
                !state.running -> TextButton(onClick = vm::startImport) { Text("Импортировать") }
            }
        },
        dismissButton = {
            if (state.result == null) TextButton(onClick = vm::closeImport) { Text(if (state.running) "Остановить" else "Отмена") }
        },
    )
}
