package io.github.glugchik.listentogether.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.room.Validation

/**
 * «Вместе», когда вы ещё не в комнате: две большие кнопки — «Создать комнату» и «Войти к другу».
 * Ник спрашиваем один раз (потом его можно поменять), пароль и сервер спрятаны в «Дополнительно».
 */
@Composable
fun TogetherStart(vm: RoomViewModel, busy: Boolean) {
    val scheme = MaterialTheme.colorScheme
    var server by rememberSaveable { mutableStateOf(vm.savedServer) }
    var nick by rememberSaveable { mutableStateOf(vm.savedNick) }
    var editingNick by rememberSaveable { mutableStateOf(vm.savedNick.isBlank()) }
    var code by rememberSaveable { mutableStateOf(vm.savedCode) }
    var password by rememberSaveable { mutableStateOf("") }
    var joinOpen by rememberSaveable { mutableStateOf(false) }
    var moreOpen by rememberSaveable { mutableStateOf(false) }
    val invite by vm.inviteCode.collectAsStateWithLifecycle()
    // открыли ссылку-приглашение — код уже подставлен и раздел «Войти» раскрыт
    LaunchedEffect(invite) { invite?.let { code = it; joinOpen = true } }
    val state by vm.active.collectAsStateWithLifecycle()
    val carry = if (state?.current != null && vm.client.room.value == null) vm.transferableCount() else 0
    val activity = LocalContext.current as? MainActivity

    Spacer(Modifier.height(8.dp))
    Text("Слушать вместе", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    Text("Музыка играет у всех одновременно, каждый может добавлять песни", color = scheme.onSurfaceVariant)

    // Ник: один раз ввели — дальше просто показываем
    Surface(color = scheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        if (editingNick) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = nick,
                    onValueChange = { nick = it.take(Validation.MAX_NICK_LENGTH) },
                    label = { Text("Как вас зовут? (видят друзья)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (vm.savedNick.isNotBlank() || nick.isNotBlank()) {
                    TextButton(onClick = { if (Validation.isValidNick(nick)) { vm.saveNick(nick); editingNick = false } }) { Text("Готово") }
                }
            }
        } else {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(scheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                    // Только как обычный текст.
                    Text(nick.trim().take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = scheme.onPrimaryContainer)
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Вы в комнате будете", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    Text(nick, style = MaterialTheme.typography.titleMedium)
                }
                TextButton(onClick = { editingNick = true }) { Text("Изменить") }
            }
        }
    }

    // Главное действие 1: создать комнату
    BigAction(
        icon = R.drawable.ic_people,
        title = if (carry > 0) "Создать комнату с этой музыкой" else "Создать комнату",
        subtitle = if (carry > 0) {
            "«${state?.current?.title}» продолжит играть у всех, переедут $carry ${tracksWord(carry)}"
        } else {
            "Друзья войдут по ссылке, коду или QR"
        },
        primary = true,
        enabled = !busy,
    ) {
        vm.saveNick(nick)
        vm.create(server, nick, password)
    }

    // Главное действие 2: войти к другу
    BigAction(
        icon = R.drawable.ic_qr_scan,
        title = "Войти к другу",
        subtitle = "По коду, QR-коду или ссылке от друга",
        primary = false,
        enabled = !busy,
    ) { joinOpen = !joinOpen }

    AnimatedVisibility(visible = joinOpen) {
        Surface(color = scheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = Validation.normalizeCode(it).take(6) },
                    label = { Text("Код комнаты") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 4.sp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { vm.saveNick(nick); vm.join(server, code, nick, password) }, enabled = !busy && code.length == 6, modifier = Modifier.fillMaxWidth()) {
                    Text("Войти")
                }
                if (activity != null) {
                    OutlinedButton(onClick = { activity.startQrScan() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Icon(painterResource(R.drawable.ic_qr_scan), null, Modifier.size(18.dp))
                        Text("  Сканировать QR друга")
                    }
                }
                Text(
                    "Получили ссылку? Просто нажмите на неё — Unison откроет комнату сам.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }

    if (busy) ConnectingIndicator(vm)

    // Редкое — спрятано
    TextButton(onClick = { moreOpen = !moreOpen }) { Text(if (moreOpen) "Скрыть дополнительное" else "Дополнительно: пароль комнаты") }
    AnimatedVisibility(visible = moreOpen) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it.take(64) },
                label = { Text("Пароль комнаты (необязательно)") },
                supportingText = { Text("Для новой комнаты или чтобы войти в комнату с паролем") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (RoomViewModel.canEditServer) {
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it.trim() },
                    label = { Text("Сервер (только в тестовой сборке)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Большая кнопка-карточка: значок, заголовок, пояснение. */
@Composable
private fun BigAction(icon: Int, title: String, subtitle: String, primary: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(24.dp),
        color = if (primary) scheme.primary else scheme.secondaryContainer,
        contentColor = if (primary) scheme.onPrimary else scheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(48.dp).background(if (primary) scheme.onPrimary.copy(alpha = 0.18f) else scheme.onSecondaryContainer.copy(alpha = 0.12f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(icon), null, Modifier.size(26.dp)) }
            Column(Modifier.padding(start = 14.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** «Подключение… / Будим сервер…» — бесплатный сервер засыпает без дела, первое подключение до минуты. */
@Composable
private fun ConnectingIndicator(vm: RoomViewModel) {
    var waited by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); waited++ } }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Column(Modifier.weight(1f)) {
                    Text(if (waited < 4) "Подключение…" else "Будим сервер…")
                    if (waited >= 4) {
                        Text(
                            "Он засыпает, когда никто не слушает. Обычно до минуты · $waited с",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(onClick = vm::cancelConnect) { Text("Отмена") }
            }
            if (waited >= 4) LinearProgressIndicator(progress = { (waited / 60f).coerceAtMost(0.95f) }, modifier = Modifier.fillMaxWidth())
        }
    }
}
