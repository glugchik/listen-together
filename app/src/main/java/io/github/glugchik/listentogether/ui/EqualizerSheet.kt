package io.github.glugchik.listentogether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.player.EqPreset
import io.github.glugchik.listentogether.player.SoundSettings
import kotlin.math.roundToInt

/** Эквалайзер: готовые настройки, 5 полос, басы и выравнивание громкости. Только для звука Unison. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EqualizerSheet(vm: RoomViewModel, onDismiss: () -> Unit) {
    val s by vm.sound.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Эквалайзер", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Switch(checked = s.enabled, onCheckedChange = { vm.setSound(s.copy(enabled = it)) })
            }
            Text(
                "Меняет звук только в Unison. В комнате друзья слышат свои настройки.",
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                EqPreset.entries.forEach { p ->
                    FilterChip(
                        selected = s.enabled && s.presetValue == p,
                        onClick = {
                            // «Свой» начинается с того, что было выбрано.
                            val custom = if (p == EqPreset.CUSTOM && s.presetValue != EqPreset.CUSTOM) s.bandsDb else s.custom
                            vm.setSound(s.copy(enabled = true, preset = p.name, custom = custom))
                        },
                        label = { Text(p.title) },
                    )
                }
            }

            SoundSettings.FREQS_HZ.forEachIndexed { i, hz ->
                val db = s.bandsDb[i]
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(freqLabel(hz), style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(64.dp))
                    Slider(
                        value = db,
                        onValueChange = { v ->
                            val bands = s.bandsDb.toMutableList().also { it[i] = (v * 2).roundToInt() / 2f }
                            vm.setSound(s.copy(enabled = true, preset = EqPreset.CUSTOM.name, custom = bands))
                        },
                        valueRange = -SoundSettings.MAX_DB..SoundSettings.MAX_DB,
                        enabled = s.enabled,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        (if (db > 0) "+" else "") + (if (db % 1f == 0f) db.toInt().toString() else db.toString()) + " дБ",
                        style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                        modifier = Modifier.width(64.dp).padding(start = 8.dp),
                    )
                }
            }

            Text("Басы: ${s.bass} %", style = MaterialTheme.typography.titleSmall)
            Slider(
                value = s.bass.toFloat(),
                onValueChange = { vm.setSound(s.copy(enabled = true, bass = it.roundToInt())) },
                valueRange = 0f..100f,
                enabled = s.enabled,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Выравнивать громкость", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Тихие песни и места чуть громче, громкие — без резких скачков",
                        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                    )
                }
                Switch(checked = s.normalize, onCheckedChange = { vm.setSound(s.copy(enabled = true, normalize = it)) }, enabled = s.enabled)
            }

            TextButton(onClick = { vm.setSound(SoundSettings(enabled = s.enabled)) }, modifier = Modifier.fillMaxWidth()) {
                Text("Сбросить настройки звука")
            }
        }
    }
}

private fun freqLabel(hz: Int) = if (hz >= 1000) "${if (hz % 1000 == 0) hz / 1000 else hz / 100 / 10.0} кГц" else "$hz Гц"
