package com.gsynk.app.core

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.core.app.NotificationCompat
import com.gsynk.app.GSYNKApp
import com.gsynk.app.R
import com.gsynk.app.ui.MainActivity
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import javax.xml.parsers.DocumentBuilderFactory

/** Одна новость из публичной RSS-ленты. Ничего личного в запрос не попадает. */
data class PulseItem(
    val id: String,
    val title: String,
    val category: String,
    val source: String,
    val url: String,
    val published: String
)

/** Снимок ленты, который можно показать даже без соединения. */
data class PulseSnapshot(
    val items: List<PulseItem> = emptyList(),
    val updatedAt: Long = 0L,
    val online: Boolean = false,
    val error: String = ""
)

/** Локальное событие часа: оно не зависит от сети и поэтому всегда есть что открыть. */
data class PulseEvent(
    val id: String,
    val kicker: String,
    val title: String,
    val body: String,
    val route: String,
    val action: String
)

/**
 * «GSYNK живёт»: онлайн-лента и небольшие события, которые не требуют ассистента.
 *
 * Источники — открытые RSS-ленты. Приложение только читает их и показывает заголовки;
 * оно не отправляет персональные данные и не выполняет текст из ленты. Последняя
 * успешная лента хранится в SharedPreferences, поэтому офлайн-режим не пустой.
 */
object PulseEngine {

    const val CACHE_TTL_MS: Long = 15L * 60L * 1000L
    const val MAX_CACHED_ITEMS: Int = 40

    private const val PREFS = "gsynk_pulse"
    private const val KEY_ITEMS = "items"
    private const val KEY_UPDATED = "updated_at"
    private const val KEY_ONLINE = "online"
    private const val KEY_ERROR = "error"
    private const val KEY_SEEN = "seen_ids"
    private const val KEY_LAST_NOTIFICATION_DAY = "last_notification_day"
    private const val KEY_LAST_ATTEMPT = "last_attempt"
    private const val MIN_ASYNC_INTERVAL_MS = 10L * 60L * 1000L
    private const val MAX_FEED_BYTES = 1_500_000
    private const val NOTIFICATION_ID = 7302

    private data class FeedSource(
        val category: String,
        val label: String,
        val url: String,
        val limit: Int
    )

    private val sources = listOf(
        FeedSource(
            category = "мир",
            label = "Google News · мир",
            url = "https://news.google.com/rss/headlines/section/topic/WORLD?hl=ru&gl=RU&ceid=RU:ru",
            limit = 7
        ),
        FeedSource(
            category = "россия",
            label = "Лента",
            url = "https://lenta.ru/rss",
            limit = 6
        ),
        FeedSource(
            category = "технологии",
            label = "Hacker News",
            url = "https://news.ycombinator.com/rss",
            limit = 5
        ),
        FeedSource(
            category = "космос",
            label = "NASA",
            url = "https://www.nasa.gov/rss/dyn/breaking_news.rss",
            limit = 4
        )
    )

    private data class FetchResult(
        val items: List<PulseItem>,
        val succeeded: Int,
        val errors: List<String>
    )

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Чтение кэша без сети — безопасно вызывать из Compose. */
    fun snapshot(context: Context): PulseSnapshot {
        val preferences = prefs(context)
        val raw = preferences.getString(KEY_ITEMS, "").orEmpty()
        val items = if (raw.isBlank()) emptyList() else decodeItems(raw)
        return PulseSnapshot(
            items = items,
            updatedAt = preferences.getLong(KEY_UPDATED, 0L),
            online = preferences.getBoolean(KEY_ONLINE, false),
            error = preferences.getString(KEY_ERROR, "").orEmpty()
        )
    }

    /**
     * Обновление для экрана. Сеть вынесена в Dispatchers.IO вызывающей стороной.
     * Если все источники недоступны, старый кэш остаётся на месте.
     */
    @Synchronized
    fun refresh(context: Context, notify: Boolean): PulseSnapshot {
        val appContext = context.applicationContext
        val preferences = prefs(appContext)
        preferences.edit().putLong(KEY_LAST_ATTEMPT, System.currentTimeMillis()).apply()
        val old = snapshot(appContext)
        val result = fetchAll()
        val now = System.currentTimeMillis()

        if (result.succeeded > 0) {
            val merged = (result.items + old.items)
                .distinctBy { it.id }
                .take(MAX_CACHED_ITEMS)
            val error = result.errors.joinToString("; ").take(240)
            save(appContext, merged, now, online = true, error = error)
            markSeenAndMaybeNotify(appContext, old.items, result.items, notify)
            return snapshot(appContext)
        }

        val error = if (result.errors.isEmpty()) {
            "ленты пока не ответили"
        } else {
            result.errors.joinToString("; ").take(240)
        }
        preferences.edit()
            .putBoolean(KEY_ONLINE, false)
            .putString(KEY_ERROR, error)
            .apply()
        return old.copy(online = false, error = error)
    }

    /**
     * Фоновый запуск без создания отдельного постоянного сервиса. Повторные вызовы
     * в течение десяти минут не плодят запросы; JobScheduler вызывает refresh напрямую.
     */
    fun refreshAsync(context: Context, notify: Boolean = true) {
        val appContext = context.applicationContext
        val preferences = prefs(appContext)
        val last = preferences.getLong(KEY_LAST_ATTEMPT, 0L)
        if (System.currentTimeMillis() - last < MIN_ASYNC_INTERVAL_MS) return
        preferences.edit().putLong(KEY_LAST_ATTEMPT, System.currentTimeMillis()).apply()
        Thread {
            runCatching { refresh(appContext, notify) }
                .onFailure { AppLog.event("Pulse", "фоновая лента: ${it.message ?: "ошибка"}") }
        }.apply {
            name = "gsynk-pulse-refresh"
            start()
        }
    }

    private fun save(
        context: Context,
        items: List<PulseItem>,
        updatedAt: Long,
        online: Boolean,
        error: String
    ) {
        runCatching {
            prefs(context).edit()
                .putString(KEY_ITEMS, encodeItems(items))
                .putLong(KEY_UPDATED, updatedAt)
                .putBoolean(KEY_ONLINE, online)
                .putString(KEY_ERROR, error)
                .apply()
        }
    }

    private fun fetchAll(): FetchResult {
        val batches = mutableListOf<List<PulseItem>>()
        val errors = mutableListOf<String>()
        var succeeded = 0
        sources.forEach { source ->
            try {
                val items = fetchFeed(source)
                batches.add(items)
                succeeded++
            } catch (error: Exception) {
                errors.add(source.label + ": " + (error.message ?: "нет ответа"))
            }
        }
        // Перемешиваем источники по кругу: иначе первые карточки всегда одни и те же.
        val max = batches.maxOfOrNull { it.size } ?: 0
        val interleaved = buildList {
            for (row in 0 until max) {
                batches.forEach { batch -> batch.getOrNull(row)?.let { add(it) } }
            }
        }
        return FetchResult(interleaved, succeeded, errors)
    }

    private fun fetchFeed(source: FeedSource): List<PulseItem> {
        val connection = (URL(source.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml")
            setRequestProperty("User-Agent", "GSYNK-Live/6.3 (Android)")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw java.io.IOException("HTTP $code")
            val xml = connection.inputStream.use { readLimited(it) }
            return parseRss(xml, source).take(source.limit)
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(input: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > MAX_FEED_BYTES) throw java.io.IOException("лента слишком большая")
            output.write(buffer, 0, count)
        }
        return output.toString("UTF-8")
    }

    /** Небольшой RSS-разбор без внешних библиотек и без загрузки внешних DTD. */
    private fun parseRss(xml: String, source: FeedSource): List<PulseItem> {
        // Даже если конкретный Android XML-парсер не поддерживает feature-флаги,
        // DOCTYPE всё равно отклоняем: внешние сущности не нужны RSS-лендам.
        if (xml.contains("<!DOCTYPE", ignoreCase = true)) {
            throw java.io.IOException("DOCTYPE в ленте запрещён")
        }
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = false
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        val document = factory.newDocumentBuilder().parse(
            ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8))
        )
        val nodes = document.getElementsByTagName("item")
        return buildList {
            for (index in 0 until nodes.length) {
                val element = nodes.item(index) as? Element ?: continue
                val title = cleanText(childText(element, "title"))
                val link = cleanText(childText(element, "link")).ifBlank {
                    cleanText(childText(element, "guid"))
                }
                if (title.isBlank() || link.isBlank()) continue
                val guid = cleanText(childText(element, "guid"))
                val id = guid.ifBlank { link }.ifBlank { title }
                add(
                    PulseItem(
                        id = Integer.toHexString(id.hashCode()),
                        title = title.take(240),
                        category = source.category,
                        source = source.label,
                        url = link,
                        published = cleanText(childText(element, "pubDate")).take(80)
                    )
                )
            }
        }
    }

    private fun childText(element: Element, tag: String): String {
        val nodes = element.getElementsByTagName(tag)
        return if (nodes.length == 0) "" else nodes.item(0)?.textContent.orEmpty()
    }

    private fun cleanText(value: String): String {
        var text = value.replace(Regex("<[^>]*>"), " ")
        text = text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
        return text.replace(Regex("\\s+"), " ").trim()
    }

    private fun encodeItems(items: List<PulseItem>): String {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("title", item.title)
                    .put("category", item.category)
                    .put("source", item.source)
                    .put("url", item.url)
                    .put("published", item.published)
            )
        }
        return array.toString()
    }

    private fun decodeItems(raw: String): List<PulseItem> = runCatching {
        val array = JSONArray(raw)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                add(
                    PulseItem(
                        id = item.optString("id"),
                        title = item.optString("title"),
                        category = item.optString("category"),
                        source = item.optString("source"),
                        url = item.optString("url"),
                        published = item.optString("published")
                    )
                )
            }
        }.filter { it.id.isNotBlank() && it.title.isNotBlank() }
    }.getOrDefault(emptyList())

    /** Не показываем поток уведомлений: первый запуск просто запоминает ленту. */
    private fun markSeenAndMaybeNotify(
        context: Context,
        oldItems: List<PulseItem>,
        incoming: List<PulseItem>,
        notify: Boolean
    ) {
        val preferences = prefs(context)
        val seen = preferences.getStringSet(KEY_SEEN, emptySet())?.toMutableSet() ?: mutableSetOf()
        val fresh = incoming.filter { it.id !in seen }
        val today = LocalDate.now().toEpochDay()
        val lastNotification = preferences.getLong(KEY_LAST_NOTIFICATION_DAY, -1L)
        val shouldNotify = notify && seen.isNotEmpty() && fresh.isNotEmpty() && lastNotification != today
        val allSeen = (seen + oldItems.map { it.id } + incoming.map { it.id })
            .filter { it.isNotBlank() }
            .takeLast(400)
            .toMutableSet()
        preferences.edit().putStringSet(KEY_SEEN, allSeen).apply()
        if (!shouldNotify) return
        val item = fresh.firstOrNull() ?: return
        notify(context, item)
        preferences.edit().putLong(KEY_LAST_NOTIFICATION_DAY, today).apply()
    }

    private fun notify(context: Context, item: PulseItem) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_PULSE, true)
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = item.title + " · " + item.category
        val notification = NotificationCompat.Builder(context, GSYNKApp.CHANNEL_PULSE)
            .setSmallIcon(R.drawable.ic_bolt)
            .setContentTitle("GSYNK живёт: " + item.category)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text + "\nНажми, чтобы открыть ленту"))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    // ————————————————————————— локальные события —————————————————————————

    private val eventPool = listOf(
        PulseEvent(
            id = "daily",
            kicker = "событие часа · само меняется",
            title = "маленькая миссия на сегодня",
            body = "Открой «Каждый день» и выполни одно задание. GSYNK сам выберет другой набор завтра — без сети и без подсказок извне.",
            route = "page:everyday",
            action = "открыть миссию"
        ),
        PulseEvent(
            id = "roulette",
            kicker = "случайный импульс",
            title = "рулетка выберет за тебя",
            body = "Одно нажатие — и приложение предложит случайную функцию. Идеально, когда хочется просто посмотреть, что внутри.",
            route = "page:surprise",
            action = "крутить рулетку"
        ),
        PulseEvent(
            id = "cipher",
            kicker = "шифр часа",
            title = "одна загадка без интернета",
            body = "Попробуй шифраторы: текст, Base64, hex или виноградный код. Событие меняется каждый час, а история остаётся на телефоне.",
            route = "page:ciphers",
            action = "открыть шифры"
        ),
        PulseEvent(
            id = "antistress",
            kicker = "пауза для пальцев",
            title = "покрути GREAL-плитки",
            body = "Бесконечная карусель и пузыри работают локально. Можно просто отдыхать глазами от новостной ленты.",
            route = "page:antistress",
            action = "включить антистресс"
        ),
        PulseEvent(
            id = "chronicle",
            kicker = "эхо дня",
            title = "посмотри, что было",
            body = "Хроника собирает события дня на устройстве. Полезно вернуться и увидеть, как менялось твоё телефонное утро.",
            route = "flag:chronicle",
            action = "открыть хронику"
        ),
        PulseEvent(
            id = "password",
            kicker = "маленький эксперимент",
            title = "сгенерируй новый пароль",
            body = "Локальный генератор создаёт пароль и QR без отправки данных в сеть. Событие не знает, что ты выбрал — всё остаётся у тебя.",
            route = "tool:password",
            action = "создать пароль"
        ),
        PulseEvent(
            id = "morse",
            kicker = "сигнал из прошлого",
            title = "передай три точки",
            body = "Морзянка превращает фонарик в маленький канал связи. Попробуй короткое сообщение или просто поиграй с миганием.",
            route = "tool:morse",
            action = "открыть морзянку"
        ),
        PulseEvent(
            id = "screen",
            kicker = "проверка реальности",
            title = "посмотри на свой экран",
            body = "AMOLED, ШИМ и мультитач — небольшая лаборатория прямо в телефоне. Измерения делаются локально, без загрузки результатов.",
            route = "lab:screen",
            action = "проверить экран"
        ),
        PulseEvent(
            id = "eyes",
            kicker = "перерыв для глаз",
            title = "проверь остроту",
            body = "Короткая таблица для глаза и цвета. GSYNK не ставит диагноз — это просто удобный инструмент проверки.",
            route = "page:eyes",
            action = "открыть проверку"
        ),
        PulseEvent(
            id = "metal",
            kicker = "поле вокруг",
            title = "найди металл",
            body = "Магнитометр показывает изменения поля рядом с телефоном. Поднеси его к металлическому предмету и посмотри на отклик.",
            route = "tool:metal",
            action = "включить металл"
        ),
        PulseEvent(
            id = "screensaver",
            kicker = "тишина на экране",
            title = "оставь телефон на полке",
            body = "Скринсейвер показывает часы без шумных уведомлений. Хороший повод вернуться к GSYNK позже, без ощущения работы.",
            route = "flag:screensaver",
            action = "открыть скринсейвер"
        ),
        PulseEvent(
            id = "easter",
            kicker = "секрет внутри",
            title = "есть ли пасхалка?",
            body = "В GSYNK спрятаны небольшие сюрпризы за действия, а не за платные подсказки. Открой раздел и посмотри на подсказки.",
            route = "page:easter",
            action = "искать секреты"
        )
    )

    /** Детерминированный выбор: один и тот же час всегда даёт одно событие. */
    fun eventNow(now: LocalDateTime = LocalDateTime.now()): PulseEvent {
        val slot = now.toLocalDate().toEpochDay() * 24L + now.hour
        return eventPool[positiveMod(slot, eventPool.size)]
    }

    /** Ручная кнопка «другое событие» — для тех, кто хочет просто поэкспериментировать. */
    fun randomEvent(roll: Int): PulseEvent {
        val seed = LocalDate.now().toEpochDay() * 131L + roll.toLong() * 37L + 11L
        return eventPool[positiveMod(seed, eventPool.size)]
    }

    private fun positiveMod(value: Long, bound: Int): Int {
        val result = (value % bound + bound) % bound
        return result.toInt()
    }
}
