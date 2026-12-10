package io.github.glugchik.listentogether.ui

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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.room.Validation
import kotlinx.coroutines.launch

private data class Page(val icon: Int, val title: String, val text: String)

private val PAGES = listOf(
    Page(R.drawable.ic_search, "Вся музыка в одном поиске", "Песни YouTube Music и SoundCloud вместе. Можно импортировать плейлисты из Spotify."),
    Page(R.drawable.ic_people, "Слушайте вместе", "Создайте комнату и позовите друзей ссылкой или QR-кодом — музыка играет у всех одновременно."),
    Page(R.drawable.ic_favorite, "Как вас зовут?", "Это имя увидят друзья в комнате. Его можно поменять в настройках."),
)

/** Знакомство при первом запуске: 3 коротких экрана и ник. */
@Composable
fun OnboardingScreen(vm: RoomViewModel) {
    val pager = rememberPagerState { PAGES.size }
    val scope = rememberCoroutineScope()
    var nick by rememberSaveable { mutableStateOf("") }
    val scheme = MaterialTheme.colorScheme

    Box(Modifier.fillMaxSize().background(scheme.background)) {
        Column(Modifier.safeDrawingPadding().fillMaxSize().padding(24.dp)) {
            Row {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { vm.finishOnboarding(nick) }) { Text("Пропустить") }
            }
            HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { i ->
                val p = PAGES[i]
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(120.dp).background(scheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(painterResource(p.icon), null, Modifier.size(56.dp), tint = scheme.onPrimaryContainer)
                    }
                    Spacer(Modifier.height(28.dp))
                    Text(p.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Text(p.text, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    if (i == PAGES.lastIndex) {
                        Spacer(Modifier.height(20.dp))
                        OutlinedTextField(
                            value = nick,
                            onValueChange = { nick = it.take(Validation.MAX_NICK_LENGTH) },
                            label = { Text("Ваш ник") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            // точки-страницы
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center) {
                repeat(PAGES.size) { i ->
                    Box(Modifier.padding(4.dp).size(if (i == pager.currentPage) 10.dp else 8.dp).background(if (i == pager.currentPage) scheme.primary else scheme.outlineVariant, CircleShape))
                }
            }
            val last = pager.currentPage == PAGES.lastIndex
            Button(
                onClick = { if (last) vm.finishOnboarding(nick) else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                enabled = !last || Validation.isValidNick(nick),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text(if (last) "Начать" else "Дальше") }
        }
    }
}
