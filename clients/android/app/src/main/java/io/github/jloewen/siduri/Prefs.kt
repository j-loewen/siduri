package io.github.jloewen.siduri

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** What the app itself remembers. Everything else is on the server. */
class Prefs(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("siduri", Context.MODE_PRIVATE)

    /** Address of the server without a path, e.g. `http://192.168.1.5:8087`. */
    var server: String?
        get() = prefs.getString("server", null)
        set(value) = prefs.edit { putString("server", value) }

    /** The web app's theme when it was last open, so the next start doesn't flash in other colours. */
    val theme: Theme?
        get() = if (prefs.contains("color")) Theme(prefs.getBoolean("dark", false), prefs.getInt("color", 0)) else null

    fun saveTheme(theme: Theme) =
        prefs.edit {
            putBoolean("dark", theme.dark)
            putInt("color", theme.color)
        }

    var askedForNotifications: Boolean
        get() = prefs.getBoolean("askedForNotifications", false)
        set(value) = prefs.edit { putBoolean("askedForNotifications", value) }
}

/** [color]: around the page, behind the system bars. */
data class Theme(val dark: Boolean, val color: Int)
