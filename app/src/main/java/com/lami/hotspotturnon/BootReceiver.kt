package com.lami.hotspotturnon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * След рестарт пуска hotspot-а отново. Wi-Fi стекът често не е готов веднага
 * след BOOT_COMPLETED, затова има начално изчакване и няколко опита.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in BOOT_ACTIONS) return
        val app = context.applicationContext
        if (!Prefs.isAutoStart(app)) return

        val pending = goAsync()
        val handler = Handler(Looper.getMainLooper())
        var attempt = 0
        var finished = false

        fun finish(result: String) {
            if (finished) return
            finished = true
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            Prefs.setLastBootResult(app, "$stamp – $result")
            Log.i(TAG, result)
            handler.removeCallbacksAndMessages(null)
            pending.finish()
        }

        fun tryStart() {
            if (finished) return
            attempt++
            if (HotspotController.isHotspotOn(app)) {
                finish("Hotspot вече е включен (опит $attempt)")
                return
            }
            HotspotController.start(app) { ok, msg ->
                Log.i(TAG, "Опит $attempt: $msg")
                when {
                    ok -> finish("OK (опит $attempt)")
                    // Системата отказва директния API – Accessibility услугата ще натисне
                    // превключвателя в Настройки (тя сама тръгва след boot).
                    HotspotAccessibilityService.isEnabled(app) -> {
                        finished = true
                        handler.removeCallbacksAndMessages(null)
                        Log.i(TAG, "API отказан ($msg) – оставям на Accessibility услугата")
                        HotspotAccessibilityService.instance?.turnOn("boot")
                        pending.finish()
                    }
                    attempt >= MAX_ATTEMPTS -> finish("Неуспех след $attempt опита: $msg")
                    else -> handler.postDelayed({ tryStart() }, RETRY_DELAY_MS)
                }
            }
        }

        handler.postDelayed({ tryStart() }, INITIAL_DELAY_MS)
        // Предпазител: broadcast-ът трябва да приключи преди ANR лимита (~60 s).
        handler.postDelayed({ finish("Таймаут след $attempt опита") }, HARD_TIMEOUT_MS)
    }

    companion object {
        private const val TAG = "BootReceiver"
        private const val INITIAL_DELAY_MS = 8_000L
        private const val RETRY_DELAY_MS = 5_000L
        private const val MAX_ATTEMPTS = 8
        private const val HARD_TIMEOUT_MS = 55_000L

        private val BOOT_ACTIONS = setOf(
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
        )
    }
}
