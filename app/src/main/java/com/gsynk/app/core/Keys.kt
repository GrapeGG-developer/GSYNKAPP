package com.gsynk.app.core

/**
 * Публичные данные репозитория GSYNK.
 *
 * Секретов в исходниках и APK быть не должно. Раньше здесь был собранный из кусков
 * GitHub-токен; он удалён. Пользователь может ввести свой токен в диагностике — он
 * хранится только в локальных настройках телефона и не попадает в репозиторий.
 */
object Keys {

    const val REPO = "GrapeGG-developer/GSYNKAPP"

    /**
     * Совместимая пустая константа для старых вызовов. Она намеренно пустая:
     * публичные чтения GitHub работают без неё, а запись требует пользовательского
     * токена из AppSettings.reportToken.
     */
    const val REPORT_TOKEN: String = ""

    /** Вшитого ключа для записи больше нет. */
    fun ready(): Boolean = REPORT_TOKEN.isNotBlank()

    /** Короткая подпись для интерфейса: показываем только начало и длину. */
    fun masked(token: String): String =
        if (token.length < 12) "не задан" else token.take(8) + "…" + token.takeLast(4) +
            " (" + token.length + " симв.)"
}
