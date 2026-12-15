package io.github.glugchik.listentogether.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.BuildConfig
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.room.Validation
import io.github.glugchik.listentogether.sources.StreamSelector

/** Настройки на весь экран: понятные разделы вместо маленького окна. */
@Composable
fun SettingsScreen(vm: RoomViewModel, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val scheme = MaterialTheme.colorScheme
    val quality by vm.quality.collectAsStateWithLifecycle()
    val autoplay by vm.autoplay.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var nick by rememberSaveable { mutableStateOf(vm.savedNick) }
    var eqOpen by rememberSaveable { mutableStateOf(false) }
    if (eqOpen) EqualizerSheet(vm, onDismiss = { eqOpen = false })

    Box(Modifier.fillMaxSize().background(scheme.background)) {
        Column(Modifier.safeDrawingPadding().fillMaxSize()) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.size(56.dp)) { Icon(painterResource(R.drawable.ic_arrow_back), "Назад") }
                Text("Настройки", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Section("Профиль") {
                    OutlinedTextField(
                        value = nick,
                        onValueChange = { nick = it.take(Validation.MAX_NICK_LENGTH) },
                        label = { Text("Ваш ник в комнатах") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (nick.trim() != vm.savedNick && Validation.isValidNick(nick)) {
                        TextButton(onClick = { vm.saveNick(nick); nick = nick.trim() }) { Text("Сохранить ник") }
                    }
                }

                Section("Звук") {
                    listOf(
                        StreamSelector.Quality.HIGH to ("Высокое" to "Opus ~160 кбит/с — лучший звук"),
                        StreamSelector.Quality.SAVER to ("Экономия трафика" to "Opus ~70 кбит/с — для мобильного интернета"),
                    ).forEach { (q, text) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = quality == q, onClick = { vm.setQuality(q) })
                            Column(Modifier.padding(start = 4.dp)) {
                                Text(text.first, style = MaterialTheme.typography.bodyLarge)
                                Text(text.second, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                    Hint("Действует со следующей песни. В комнате у всех всегда высокое качество — так звук не расходится.")
                    val sound by vm.sound.collectAsStateWithLifecycle()
                    OutlinedButton(onClick = { eqOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (sound.enabled) "Эквалайзер: ${sound.presetValue.title}" else "Эквалайзер и басы")
                    }
                }

                Section("Музыка") {
                    SwitchRow("Автопродолжение", "Похожие песни, когда очередь закончится", autoplay, vm::setAutoplay)
                    OutlinedButton(onClick = { vm.openImport() }, modifier = Modifier.fillMaxWidth()) { Text("Импорт плейлиста из Spotify или SoundCloud") }
                }

                Section("Плеер") { WaveSettings(vm) }

                Section("Рабочий стол") {
                    Hint("Виджет: что играет, кнопки, «Мой QR» и «Сканер».")
                    OutlinedButton(onClick = { requestWidget(context) }, modifier = Modifier.fillMaxWidth()) { Text("Добавить виджет на экран") }
                }

                Section("О приложении") {
                    Text("Unison ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge)
                    Hint("Слушайте музыку вместе с друзьями. Бесплатно, без рекламы и аккаунтов.")
                    OutlinedButton(onClick = vm::checkUpdatesNow, modifier = Modifier.fillMaxWidth()) { Text("Проверить обновления") }
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(RELEASES_URL)))
                        }
                    }) { Text("Страница со всеми версиями") }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

private const val RELEASES_URL = "https://github.com/glugchik/listen-together/releases"

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Android сам предложит поставить виджет (если оболочка это умеет), иначе — подсказка. */
fun requestWidget(context: android.content.Context) {
    val mgr = android.appwidget.AppWidgetManager.getInstance(context)
    val ok = mgr.isRequestPinAppWidgetSupported &&
        mgr.requestPinAppWidget(
            android.content.ComponentName(context, io.github.glugchik.listentogether.widget.PlayerWidgetProvider::class.java),
            null,
            null,
        )
    if (!ok) {
        android.widget.Toast.makeText(context, "Удерживайте пустое место на рабочем столе → Виджеты → Unison", android.widget.Toast.LENGTH_LONG).show()
    }
}
