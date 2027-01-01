package com.gsynk.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.gsynk.app.core.AppLog

/**
 * GSYNK — мультитул: расписание яркости и громкости, шифры и анонимность,
 * Grape Link по NFC, модели GSYNK-AI с вашего ПК, сцены, мини-игры и хакерский набор
 * инструментов. Локальные данные хранятся на устройстве; интернет нужен только для
 * проверки обновлений и публичной живой ленты новостей.
 */
class GSYNKApp : Application() {

    override fun onCreate() {
        super.onCreate()
        createChannels()
        // приём сбоев и журнал: включаются раньше всего остального
        AppLog.install(this)
        // глубокое чтение железа (память, тепловые зоны) работает без Compose —
        // поэтому держим ссылку на приложение в одном месте
        com.gsynk.app.core.AppContextHolder.install(this)
        com.gsynk.app.core.Skin.load(this)
        // Первый запуск уже установленной новой версии: скачанный ею же APK больше
        // не нужен и не должен лежать в кэше. Уборка в отдельном потоке, чтобы не
        // тормозить старт приложения чтением архивного манифеста.
        Thread {
            runCatching { com.gsynk.app.core.UpdateChecker.cleanupDownloadedUpdates(this) }
        }.apply {
            name = "gsynk-update-cleanup"
            start()
        }
        // Фоновая проверка обновлений и живой ленты: система будит приложение,
        // чтобы новое находило телефон даже с закрытым приложением.
        com.gsynk.app.core.UpdateJobs.schedule(this)
        com.gsynk.app.core.PulseJobs.schedule(this)
        com.gsynk.app.core.PulseJobs.refreshIfStale(this)
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java) ?: return

        // Применение правил
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_APPLY,
                getString(R.string.notif_channel_apply),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_apply_desc)
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
        )

        // Обновления приложения
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_UPDATES,
                getString(R.string.notif_channel_updates),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = getString(R.string.notif_channel_updates_desc)
                setShowBadge(true)
                enableVibration(true)
                setSound(null, null)
            }
        )

        // Новые материалы живой ленты: не чаще одного уведомления в день.
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PULSE,
                getString(R.string.notif_channel_pulse),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = getString(R.string.notif_channel_pulse_desc)
                setShowBadge(true)
                enableVibration(false)
                setSound(null, null)
            }
        )
    }

    companion object {
        const val CHANNEL_APPLY = "gsynk_apply"
        const val CHANNEL_UPDATES = "gsynk_updates"
        const val CHANNEL_PULSE = "gsynk_pulse"
    }
}
