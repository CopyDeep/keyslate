package com.copydeep.keyslate.i18n

import android.content.Context
import java.util.Locale

/**
 * User-configurable display language preference persisted in [com.copydeep.keyslate.session.CanvasConfig].
 */
enum class AppLanguage(val key: String) {
    SYSTEM("system"),
    ZH_CN("zh_cn"),
    EN("en");

    companion object {
        fun fromKey(raw: String?): AppLanguage = tryParse(raw) ?: SYSTEM

        fun tryParse(raw: String?): AppLanguage? = when (raw?.trim()?.lowercase(Locale.ROOT)?.replace('-', '_')) {
            "system", "auto", "default" -> SYSTEM
            "zh", "zh_cn", "zh_hans", "cn", "chinese" -> ZH_CN
            "en", "en_us", "en_gb", "english" -> EN
            else -> null
        }
    }
}

/**
 * Concrete active display language after resolving [AppLanguage.SYSTEM] against the system locale.
 */
enum class ResolvedLanguage(val key: String) {
    ZH_CN("zh_cn"),
    EN("en"),
}

/**
 * Pure-Kotlin locale resolver:
 * - [AppLanguage.ZH_CN] -> [ResolvedLanguage.ZH_CN]
 * - [AppLanguage.EN] -> [ResolvedLanguage.EN]
 * - [AppLanguage.SYSTEM] -> [ResolvedLanguage.ZH_CN] strictly for Simplified Chinese locales
 *   (`zh-Hans*`, `zh-CN`, `zh-SG`), and [ResolvedLanguage.EN] for all other locales
 *   (including Traditional Chinese `zh-TW` / `zh-HK` / `zh-MO` / `zh-Hant*`).
 */
object LanguageResolver {

    internal fun isSimplifiedChinese(locale: Locale): Boolean {
        if (!locale.language.equals("zh", ignoreCase = true)) return false
        val script = locale.script
        if (script.isNotEmpty()) {
            return script.equals("Hans", ignoreCase = true)
        }
        return locale.country.equals("CN", ignoreCase = true) ||
            locale.country.equals("SG", ignoreCase = true)
    }

    fun resolve(preference: AppLanguage, systemLocale: Locale): ResolvedLanguage = when (preference) {
        AppLanguage.ZH_CN -> ResolvedLanguage.ZH_CN
        AppLanguage.EN -> ResolvedLanguage.EN
        AppLanguage.SYSTEM -> if (isSimplifiedChinese(systemLocale)) {
            ResolvedLanguage.ZH_CN
        } else {
            ResolvedLanguage.EN
        }
    }

    fun systemLocaleOf(context: Context): Locale {
        val locales = context.resources.configuration.locales
        return if (!locales.isEmpty) locales[0] else Locale.getDefault()
    }

    fun resolve(context: Context, preference: AppLanguage): ResolvedLanguage =
        resolve(preference, systemLocaleOf(context))
}
