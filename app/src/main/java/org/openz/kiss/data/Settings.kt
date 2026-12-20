package org.openz.kiss.data

import android.content.Context
import org.openz.kiss.engine.SortBy
import org.openz.kiss.engine.ThemeMode

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("openz_kiss_settings", Context.MODE_PRIVATE)

    var themeMode: ThemeMode
        get() = runCatching {
            ThemeMode.valueOf(prefs.getString("theme_mode", ThemeMode.DARK.name) ?: ThemeMode.DARK.name)
        }.getOrDefault(ThemeMode.DARK)
        set(value) = prefs.edit().putString("theme_mode", value.name).apply()

    var showHidden: Boolean
        get() = prefs.getBoolean("show_hidden", false)
        set(value) = prefs.edit().putBoolean("show_hidden", value).apply()

    var confirmDelete: Boolean
        get() = prefs.getBoolean("confirm_delete", true)
        set(value) = prefs.edit().putBoolean("confirm_delete", value).apply()

    var sortBy: SortBy
        get() = runCatching {
            SortBy.valueOf(prefs.getString("sort_by", SortBy.NAME.name) ?: SortBy.NAME.name)
        }.getOrDefault(SortBy.NAME)
        set(value) = prefs.edit().putString("sort_by", value.name).apply()

    var sortAsc: Boolean
        get() = prefs.getBoolean("sort_asc", true)
        set(value) = prefs.edit().putBoolean("sort_asc", value).apply()
}
