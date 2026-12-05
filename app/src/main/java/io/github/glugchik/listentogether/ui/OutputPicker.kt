package io.github.glugchik.listentogether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.player.OutputDevices
import io.github.glugchik.listentogether.ui.components.outputIcon

/**
 * «Где играет музыка»: все подключённые устройства — телефон, Bluetooth-наушники и колонки, провод, USB.
 * Новое устройство подключается в настройках Bluetooth (кнопка внизу).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutputPickerSheet(vm: RoomViewModel, onDismiss: () -> Unit) {
    val devices by vm.outputDevices.collectAsStateWithLifecycle()
    val selected by vm.selectedOutput.collectAsStateWithLifecycle()
    val current = devices.firstOrNull { it.id == selected } ?: OutputDevices.automatic(devices)
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Где играет музыка", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            devices.forEach { d ->
                val isCurrent = d.id == current?.id
                Surface(
                    onClick = { vm.selectOutput(d.id); onDismiss() },
                    shape = RoundedCornerShape(16.dp),
                    color = if (isCurrent) scheme.secondaryContainer else scheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(outputIcon(d.kind)), null, Modifier.size(24.dp), tint = if (isCurrent) scheme.primary else scheme.onSurfaceVariant)
                        // Названия устройств — только как обычный текст.
                        Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 14.dp))
                        RadioButton(selected = isCurrent, onClick = { vm.selectOutput(d.id); onDismiss() })
                    }
                }
            }
            if (devices.size <= 1) {
                Text(
                    "Подключите наушники или колонку по Bluetooth или проводом — они появятся здесь.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = {
                runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }
            }) {
                Icon(painterResource(R.drawable.ic_bluetooth), null, Modifier.size(18.dp))
                Text("  Подключить новое устройство")
            }
        }
    }
}
