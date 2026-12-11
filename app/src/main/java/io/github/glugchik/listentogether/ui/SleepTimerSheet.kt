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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.R
import kotlinx.coroutines.delay

/** Окно «Таймер сна»: через 15/30/45/60 минут или после этой песни; в конце музыка плавно затихает. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepTimerSheet(vm: RoomViewModel, inRoom: Boolean, onDismiss: () -> Unit) {
    val timer by vm.sleepTimer.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(timer) {
        while (timer != null) { now = android.os.SystemClock.elapsedRealtime(); delay(1000) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_bedtime), null, Modifier.size(26.dp), tint = scheme.primary)
                Text("  Таймер сна", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            val t = timer
            if (t != null) {
                val text = if (t.endOfTrack) "Музыка выключится после этой песни"
                else "Музыка выключится через ${formatLeft((t.endAtElapsed ?: now) - now)}"
                Surface(shape = RoundedCornerShape(16.dp), color = scheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(text, style = MaterialTheme.typography.titleMedium, color = scheme.onPrimaryContainer)
                        OutlinedButton(onClick = { vm.cancelSleepTimer(); onDismiss() }, modifier = Modifier.padding(top = 8.dp)) {
                            Text("Выключить таймер")
                        }
                    }
                }
                Text("Поставить заново:", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            }
            listOf(15, 30, 45, 60).forEach { m ->
                Option("Через $m минут") { vm.startSleepTimer(m); onDismiss() }
            }
            Option("После этой песни") { vm.sleepAfterThisTrack(); onDismiss() }
            Text(
                if (inRoom) "В конце музыка плавно затихнет, и ты выйдешь из комнаты — у друзей музыка продолжится."
                else "В конце музыка плавно затихнет и встанет на паузу.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun Option(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
    }
}

/** «23 мин», «1 ч 5 мин», «45 с». */
internal fun formatLeft(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0) + 999) / 1000
    if (totalSec < 60) return "$totalSec с"
    val min = (totalSec + 59) / 60
    return if (min >= 60) "${min / 60} ч ${min % 60} мин" else "$min мин"
}
