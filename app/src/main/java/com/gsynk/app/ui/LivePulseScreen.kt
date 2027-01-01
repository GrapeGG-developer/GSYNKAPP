package com.gsynk.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gsynk.app.core.PulseEngine
import com.gsynk.app.core.PulseItem
import com.gsynk.app.ui.theme.GrapeCyan
import com.gsynk.app.ui.theme.GrapeGreen
import com.gsynk.app.ui.theme.GrapeVioletSoft
import com.gsynk.app.ui.theme.TextDim
import com.gsynk.app.ui.theme.TextPrimary
import com.gsynk.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Живая лента и события GSYNK.
 *
 * Экран не требует входа и не просит токен: источники публичные, а кэш доступен
 * без сети. Кнопка «обновить» только просит сеть; фон делает то же самое позже.
 */
@Composable
fun LivePulseScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(PulseEngine.snapshot(context)) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshRequest by remember { mutableIntStateOf(0) }
    var eventRoll by remember { mutableIntStateOf(0) }
    val event = remember(eventRoll) {
        if (eventRoll == 0) PulseEngine.eventNow() else PulseEngine.randomEvent(eventRoll)
    }

    LaunchedEffect(refreshRequest) {
        val current = PulseEngine.snapshot(context)
        if (refreshRequest == 0 && current.updatedAt > 0L &&
            System.currentTimeMillis() - current.updatedAt < PulseEngine.CACHE_TTL_MS
        ) {
            snapshot = current
            return@LaunchedEffect
        }
        refreshing = true
        try {
            snapshot = withContext(Dispatchers.IO) {
                PulseEngine.refresh(context, notify = false)
            }
        } catch (_: Exception) {
            snapshot = PulseEngine.snapshot(context).copy(online = false)
        } finally {
            refreshing = false
        }
    }

    val status = when {
        refreshing -> "обновляю ленты…"
        snapshot.online -> "онлайн · материалов: ${snapshot.items.size}"
        snapshot.items.isNotEmpty() -> "offline кэш · материалов: ${snapshot.items.size}"
        else -> "события работают без интернета"
    }

    GrapeScreen(title = "GSYNK живёт", subtitle = status, onBack = onBack) {
        SurfaceCard(borderColor = if (snapshot.online) GrapeGreen.copy(alpha = 0.45f) else GrapeVioletSoft.copy(alpha = 0.4f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(if (snapshot.online) GrapeGreen else TextDim)
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (snapshot.online) "лента на связи" else "лента сохранена на телефоне",
                        color = TextPrimary,
                        fontSize = Gioui.Type.groupHeader,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "последнее обновление: ${formatUpdated(snapshot.updatedAt)}",
                        color = TextDim,
                        fontSize = Gioui.Type.caption
                    )
                }
            }
            Spacer(Modifier.height(9.dp))
            Text(
                text = "Мир · Россия · технологии · космос. Открытые RSS-ленты, без входа и токена.",
                color = TextSecondary,
                fontSize = Gioui.Type.body
            )
            if (snapshot.error.isNotBlank()) {
                Spacer(Modifier.height(7.dp))
                Text(
                    text = snapshot.error,
                    color = GrapeCyan,
                    fontSize = Gioui.Type.caption
                )
            }
            Spacer(Modifier.height(12.dp))
            SecondaryButton(
                text = if (refreshing) "обновляю…" else "обновить ленту",
                onClick = { refreshRequest++ },
                modifier = Modifier.fillMaxWidth(),
                enabled = !refreshing
            )
        }

        Spacer(Modifier.height(14.dp))
        SurfaceCard(borderColor = GrapeVioletSoft.copy(alpha = 0.55f)) {
            Text(
                text = event.kicker,
                color = GrapeCyan,
                fontSize = Gioui.Type.caption,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(7.dp))
            Text(
                text = event.title,
                color = TextPrimary,
                fontSize = Gioui.Type.pageTitle,
                fontWeight = FontWeight.Light
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = event.body,
                color = TextSecondary,
                fontSize = Gioui.Type.body
            )
            Spacer(Modifier.height(12.dp))
            PrimaryButton(
                text = event.action,
                onClick = { Router.go(event.route) },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                text = "другое событие",
                onClick = { eventRoll++ },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("лента мира и науки")
        Text(
            text = "Нажми на карточку, чтобы прочитать материал у источника. Если связь пропала, останется последняя сохранённая лента.",
            color = TextDim,
            fontSize = Gioui.Type.caption
        )
        Spacer(Modifier.height(9.dp))

        if (snapshot.items.isEmpty()) {
            SurfaceCard {
                Text(
                    text = "Пока нет сохранённых новостей. Нажми «обновить ленту» при подключённой сети — события и остальные инструменты GSYNK работают и без неё.",
                    color = TextPrimary,
                    fontSize = Gioui.Type.body
                )
            }
        } else {
            snapshot.items.take(12).forEach { item ->
                NewsCard(item = item, onOpen = { openArticle(context, item.url) })
                Spacer(Modifier.height(9.dp))
            }
        }

        Spacer(Modifier.height(8.dp))
        SurfaceCard(borderColor = GrapeVioletSoft.copy(alpha = 0.35f)) {
            Text(
                text = "Как это живёт без меня: JobScheduler обновляет ленту в фоне, кэш переживает перезагрузку, а событие часа меняется само. Уведомление приходит не чаще одного раза в день и только при новых материалах.",
                color = TextDim,
                fontSize = Gioui.Type.caption
            )
        }
    }
}

@Composable
private fun NewsCard(item: PulseItem, onOpen: () -> Unit) {
    SurfaceCard(onClick = onOpen, borderColor = GrapeVioletSoft.copy(alpha = 0.35f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = item.category,
                color = GrapeCyan,
                fontSize = Gioui.Type.caption,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = item.source,
                color = TextDim,
                fontSize = Gioui.Type.caption,
                maxLines = 1
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = item.title,
            color = TextPrimary,
            fontSize = Gioui.Type.groupHeader,
            fontWeight = FontWeight.Medium
        )
        if (item.published.isNotBlank()) {
            Spacer(Modifier.height(5.dp))
            Text(
                text = item.published,
                color = TextDim,
                fontSize = Gioui.Type.caption
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = "открыть источник ↗",
            color = GrapeCyan,
            fontSize = Gioui.Type.caption
        )
    }
}

private fun formatUpdated(timestamp: Long): String {
    if (timestamp <= 0L) return "ещё не было"
    return SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(timestamp))
}

private fun openArticle(context: Context, url: String) {
    val uri = Uri.parse(url)
    if (uri.scheme != "http" && uri.scheme != "https") return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    }
}
