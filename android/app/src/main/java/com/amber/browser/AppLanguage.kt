package com.amber.browser

import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.util.Locale

internal enum class Language(val tag: String) {
    SYSTEM(""), ENGLISH("en"), CHINESE("zh-Hans");

    companion object {
        fun fromTag(tag: String): Language = when (Locale.forLanguageTag(tag).language) {
            "zh" -> CHINESE
            "en" -> ENGLISH
            else -> SYSTEM
        }

        fun resolve(choice: Language, preferred: List<Locale>): Locale {
            val match = if (choice == SYSTEM) preferred.asSequence()
                .map { fromTag(it.toLanguageTag()) }.firstOrNull { it != SYSTEM } else choice
            return if (match == CHINESE) Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH
        }
    }
}

// One observable, application-scoped snapshot for Compose, callbacks and services.
// Never retain an Activity or recreate a WebView to change the interface language.
internal object AppLanguage {
    private const val KEY = "language"
    private fun preferences(app: Application) = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private var initialized = false
    var choice by mutableStateOf(Language.SYSTEM)
        private set
    var locale by mutableStateOf(Locale.ENGLISH)
        private set
    internal var lookup by mutableStateOf<(Int) -> String>({ error("Language not initialized") })

    fun initialize(app: Application) {
        // Migrate a pre-Android 13 selection once, without overriding a system selection.
        if (Build.VERSION.SDK_INT >= 33 && preferences(app).contains(KEY)) {
            val manager = app.getSystemService(LocaleManager::class.java)
            val previous = preferences(app).getString(KEY, "").orEmpty()
            if (manager.applicationLocales.isEmpty && previous.isNotEmpty()) {
                manager.applicationLocales = LocaleList.forLanguageTags(previous)
            }
            preferences(app).edit { remove(KEY) }
        }
        refresh(app)
    }

    fun select(app: Application, next: Language) {
        if (choice == next) return
        if (Build.VERSION.SDK_INT >= 33) {
            app.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(next.tag)
        } else {
            preferences(app).edit { putString(KEY, next.tag) }
        }
        refresh(app)
    }

    fun refresh(app: Application) {
        val system: LocaleList
        if (Build.VERSION.SDK_INT >= 33) {
            val manager = app.getSystemService(LocaleManager::class.java)
            choice = Language.fromTag(manager.applicationLocales.toLanguageTags().substringBefore(','))
            system = manager.systemLocales
        } else {
            choice = Language.fromTag(preferences(app).getString(KEY, "").orEmpty())
            system = Resources.getSystem().configuration.locales
        }
        val next = Language.resolve(choice, List(system.size()) { system[it] })
        if (initialized && locale == next) return
        locale = next
        initialized = true
        lookup = localizedResources(app, next)::getString
    }

    // Also used on Android 8–12 where the process locale follows the device.
    fun localizedResources(app: Application, target: Locale): Resources {
        val config = Configuration().apply { setLocale(target) }
        return app.createConfigurationContext(config).resources
    }
}

internal fun appString(@StringRes id: Int, vararg args: Any?): String {
    val pattern = AppLanguage.lookup(id)
    return if (args.isEmpty()) pattern else String.format(AppLanguage.locale, pattern, *args)
}
