package com.lami.hotspotturnon

import android.content.Context
import androidx.core.content.edit

object Prefs {
    private const val FILE = "hotspot_prefs"
    private const val KEY_AUTO_START = "auto_start_on_boot"
    private const val KEY_LAST_RESULT = "last_boot_result"

    @Volatile
    private var migrated = false

    /**
     * Device-protected storage: достъпно и преди първото отключване с PIN,
     * за да може BootReceiver да прочете настройката при LOCKED_BOOT_COMPLETED.
     */
    private fun sp(context: Context): android.content.SharedPreferences {
        val app = context.applicationContext
        val dps = app.createDeviceProtectedStorageContext()
        if (!migrated) {
            migrated = true
            // Еднократно преместване на старите настройки (ако има) от обикновеното хранилище.
            runCatching { dps.moveSharedPreferencesFrom(app, FILE) }
        }
        return dps.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    fun isAutoStart(context: Context): Boolean = sp(context).getBoolean(KEY_AUTO_START, false)

    fun setAutoStart(context: Context, value: Boolean) =
        sp(context).edit { putBoolean(KEY_AUTO_START, value) }

    fun lastBootResult(context: Context): String = sp(context).getString(KEY_LAST_RESULT, "") ?: ""

    fun setLastBootResult(context: Context, value: String) =
        sp(context).edit { putString(KEY_LAST_RESULT, value) }
}
