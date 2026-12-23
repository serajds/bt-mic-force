package com.btmicforce

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * لغة التطبيق: العربية أو الإنجليزية.
 * تتبع لغة الهاتف أول مرة، ثم يُحفظ اختيار المستخدم من الزر أعلى الشاشة.
 */
object AppLanguage {
    private const val PREFS = "settings"
    private const val KEY = "language"
    const val ARABIC = "ar"
    const val ENGLISH = "en"

    fun current(context: Context): String =
        prefs(context).getString(KEY, null)
            ?: if (Locale.getDefault().language == ARABIC) ARABIC else ENGLISH

    fun set(context: Context, language: String) {
        prefs(context).edit().putString(KEY, language).apply()
    }

    /** نسخة من السياق تقرأ النصوص واتجاه الكتابة باللغة المختارة. */
    fun wrap(context: Context): Context {
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale.forLanguageTag(current(context)))
        return context.createConfigurationContext(config)
    }

    // لا نستخدم applicationContext لأنه غير متاح بعد أثناء attachBaseContext
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
