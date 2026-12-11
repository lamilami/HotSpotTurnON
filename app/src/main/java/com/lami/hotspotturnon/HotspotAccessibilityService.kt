package com.lami.hotspotturnon

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.ComponentName
import android.graphics.Path
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Резервен път, когато системата отказва startTethering на обикновено приложение
 * (Android 16 / HyperOS връща NO_CHANGE_TETHERING_PERMISSION):
 * отваря екрана Настройки → Wi-Fi hotspot и натиска превключвателя „Portable hotspot“,
 * както би го натиснал човек.
 *
 * Работи само след отключване на устройството (Accessibility услугите не тръгват
 * преди първото отключване), затова телефонът трябва да е без PIN/парола
 * и със заключване на екрана „Няма“.
 */
class HotspotAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var attempt = 0
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "Service connected, uptime=${SystemClock.elapsedRealtime() / 1000}s")
        // Услугата се свързва след всеки рестарт (и при включване/обновяване на приложението).
        // Пускаме веднъж за всеки рестарт, без значение кога е отключен телефонът.
        val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)
        if (Prefs.isAutoStart(this) && boot != Prefs.handledBootCount(this)) {
            Prefs.setHandledBootCount(this, boot)
            handler.postDelayed({ turnOn("boot #$boot") }, BOOT_DELAY_MS)
        }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        handler.removeCallbacksAndMessages(null)
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    /** Пуска hotspot-а чрез натискане на превключвателя в Настройки. */
    fun turnOn(reason: String) {
        if (running) return
        if (HotspotController.isHotspotOn(this)) {
            report("Hotspot вече е включен ($reason)")
            return
        }
        running = true
        attempt = 0
        acquireWakeLock()
        dismissKeyguardThen(reason, SystemClock.uptimeMillis() + KEYGUARD_WAIT_MS, swiped = false)
    }

    /**
     * Настройките не се отварят върху заключен екран. При заключване без PIN
     * (часовникът след рестарт) го махаме: първо чрез requestDismissKeyguard,
     * а ако не стане — с жест „плъзгане нагоре“.
     */
    private fun dismissKeyguardThen(reason: String, deadline: Long, swiped: Boolean) {
        if (stopIfAlreadyOn(reason)) return
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) {
            nextAttempt(reason)
            return
        }
        if (km.isKeyguardSecure) {
            done("Екранът е заключен с PIN/парола – махни заключването ($reason)", goHome = false)
            return
        }
        if (SystemClock.uptimeMillis() > deadline) {
            done("Заключеният екран не се маха ($reason)", goHome = false)
            return
        }
        val remaining = deadline - SystemClock.uptimeMillis()
        var didSwipe = swiped
        if (remaining > KEYGUARD_WAIT_MS - POLL_MS) {
            // Първо извикване: невидим екран, който иска от системата да махне заключването.
            Log.i(TAG, "Заключен екран без PIN – премахване")
            runCatching {
                startActivity(
                    Intent(this, DismissKeyguardActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure { Log.w(TAG, "DismissKeyguardActivity failed", it) }
        } else if (!didSwipe && remaining < KEYGUARD_WAIT_MS / 2) {
            // Ако след половината време още стои – плъзгане нагоре, както би направил човек.
            Log.i(TAG, "Заключеният екран още стои – плъзгане нагоре")
            swipeUp()
            didSwipe = true
        }
        handler.postDelayed({ dismissKeyguardThen(reason, deadline, didSwipe) }, POLL_MS)
    }

    private fun swipeUp() {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val path = Path().apply {
            moveTo(x, dm.heightPixels * 0.85f)
            lineTo(x, dm.heightPixels * 0.25f)
        }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 300))
                .build(),
            null, null
        )
    }

    /**
     * Hotspot-ът може да тръгне и по друг път (BootReceiver през API) докато
     * услугата още опитва – тогава спираме с успех вместо да продължаваме.
     */
    private fun stopIfAlreadyOn(reason: String): Boolean {
        if (!HotspotController.isHotspotOn(this)) return false
        done("Hotspot вече е включен (опит $attempt, $reason)", goHome = attempt > 0)
        return true
    }

    private fun nextAttempt(reason: String) {
        if (stopIfAlreadyOn(reason)) return
        attempt++
        if (attempt > MAX_ATTEMPTS) {
            done("Неуспех след ${attempt - 1} опита през Настройки ($reason)", goHome = true)
            return
        }
        Log.i(TAG, "Опит $attempt ($reason): отваряне на настройките за hotspot")
        try {
            startActivity(
                Intent().setComponent(SETTINGS_COMPONENT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Cannot open WifiTetherSettings, fallback to action", t)
            runCatching {
                startActivity(
                    Intent("com.android.settings.WIFI_TETHER_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        val deadline = SystemClock.uptimeMillis() + SCREEN_WAIT_MS
        handler.postDelayed({ findAndClick(reason, deadline) }, POLL_MS)
    }

    private fun findAndClick(reason: String, deadline: Long) {
        val root = rootInActiveWindow
        val switch = root?.takeIf { it.packageName == SETTINGS_PKG }?.let(::findHotspotSwitch)
        if (switch == null) {
            if (stopIfAlreadyOn(reason)) return
            if (SystemClock.uptimeMillis() < deadline) {
                handler.postDelayed({ findAndClick(reason, deadline) }, POLL_MS)
            } else {
                handler.postDelayed({ nextAttempt(reason) }, RETRY_MS)
            }
            return
        }
        if (switch.isChecked) {
            verify(reason, SystemClock.uptimeMillis() + VERIFY_WAIT_MS)
            return
        }
        val clicked = switch.performAction(AccessibilityNodeInfo.ACTION_CLICK) ||
            clickableAncestor(switch)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        Log.i(TAG, "Натиснат превключвател: $clicked")
        handler.postDelayed({ confirmDialogIfAny() }, POLL_MS)
        verify(reason, SystemClock.uptimeMillis() + VERIFY_WAIT_MS)
    }

    private fun verify(reason: String, deadline: Long) {
        if (HotspotController.isHotspotOn(this)) {
            done("OK през Настройки (опит $attempt, $reason)", goHome = true)
            return
        }
        if (SystemClock.uptimeMillis() < deadline) {
            confirmDialogIfAny()
            handler.postDelayed({ verify(reason, deadline) }, POLL_MS)
        } else {
            handler.postDelayed({ nextAttempt(reason) }, RETRY_MS)
        }
    }

    /** Ако системата покаже диалог за потвърждение – натиска положителния бутон. */
    private fun confirmDialogIfAny() {
        val root = rootInActiveWindow ?: return
        if (root.packageName != SETTINGS_PKG && root.packageName != "android") return
        val button = findNode(root) { n ->
            n.isClickable && n.className?.toString()?.endsWith("Button") == true &&
                CONFIRM_TEXTS.any { n.text?.toString().equals(it, ignoreCase = true) }
        } ?: root.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull()
        button?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /**
     * Търси реда „Portable hotspot“ по заглавие; ако езикът е друг —
     * най-горния превключвател на екрана (на HyperOS това е именно hotspot-ът).
     */
    private fun findHotspotSwitch(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val titles = root.findAccessibilityNodeInfosByViewId("android:id/title")
        titles.firstOrNull { t -> HOTSPOT_TITLES.any { t.text?.toString().equals(it, ignoreCase = true) } }
            ?.let { title -> switchInRow(title)?.let { return it } }

        val switches = mutableListOf<AccessibilityNodeInfo>()
        collect(root, switches) { it.isCheckable && it.className?.toString()?.endsWith("Switch") == true }
        return switches.minByOrNull { n ->
            android.graphics.Rect().also(n::getBoundsInScreen).top
        }
    }

    /** От заглавието се качва до реда и намира превключвателя в него. */
    private fun switchInRow(title: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var node: AccessibilityNodeInfo? = title.parent
        repeat(4) {
            val n = node ?: return null
            if (n.isCheckable) return n
            findNode(n) { it.isCheckable }?.let { return it }
            node = n.parent
        }
        return null
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = node.parent
        while (n != null && !n.isClickable) n = n.parent
        return n
    }

    private fun findNode(
        root: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (predicate(root)) return root
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            findNode(child, predicate)?.let { return it }
        }
        return null
    }

    private fun collect(
        root: AccessibilityNodeInfo,
        out: MutableList<AccessibilityNodeInfo>,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ) {
        if (predicate(root)) out += root
        for (i in 0 until root.childCount) root.getChild(i)?.let { collect(it, out, predicate) }
    }

    private fun done(result: String, goHome: Boolean) {
        handler.removeCallbacksAndMessages(null)
        running = false
        if (goHome) performGlobalAction(GLOBAL_ACTION_HOME)
        report(result)
        releaseWakeLock()
    }

    private fun report(result: String) {
        Log.i(TAG, result)
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        Prefs.setLastBootResult(this, "$stamp – $result")
        lastListener?.invoke(result)
    }

    @Suppress("DEPRECATION")
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        // ACQUIRE_CAUSES_WAKEUP: настройките не се отварят при изгаснал екран.
        wakeLock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "HotSpotTurnON:toggle"
        ).apply { acquire(WAKE_TIMEOUT_MS) }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    companion object {
        private const val TAG = "HotspotA11y"
        private const val SETTINGS_PKG = "com.android.settings"
        private val SETTINGS_COMPONENT =
            ComponentName(SETTINGS_PKG, "com.android.settings.Settings\$WifiTetherSettingsActivity")

        private val HOTSPOT_TITLES = listOf(
            "Portable hotspot", "Wi-Fi hotspot", "Wi‑Fi hotspot", "Hotspot",
            "Преносима точка за достъп", "Точка за достъп", "Преносима гореща точка",
            "Wi-Fi точка за достъп", "Мобилна точка за достъп"
        )
        private val CONFIRM_TEXTS = listOf("OK", "Turn on", "Allow", "Continue", "Yes",
            "ОК", "Включи", "Включване", "Разреши", "Продължи", "Да")

        private const val BOOT_DELAY_MS = 10_000L
        private const val KEYGUARD_WAIT_MS = 12_000L
        private const val POLL_MS = 700L
        private const val SCREEN_WAIT_MS = 10_000L
        private const val VERIFY_WAIT_MS = 8_000L
        private const val RETRY_MS = 3_000L
        private const val MAX_ATTEMPTS = 5
        private const val WAKE_TIMEOUT_MS = 2 * 60_000L

        @Volatile
        var instance: HotspotAccessibilityService? = null
            private set

        /** Извиква се с резултата от последното превключване (main thread). */
        var lastListener: ((String) -> Unit)? = null

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val me = ComponentName(context, HotspotAccessibilityService::class.java)
            return enabled.split(':').any {
                ComponentName.unflattenFromString(it) == me
            }
        }
    }
}
