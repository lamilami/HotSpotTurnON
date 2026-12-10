package com.lami.hotspotturnon

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

/**
 * Пуска Wi-Fi hotspot без root чрез скрития @SystemApi
 * TetheringManager.startTethering(TetheringRequest, Executor, StartTetheringCallback).
 *
 * Системата приема заявката от обикновено приложение, ако:
 *  - приложението има WRITE_SETTINGS (Settings.System.canWrite == true);
 *  - операторът не изисква entitlement/provisioning проверка за tethering.
 *
 * SSID и паролата НЕ се задават оттук (за това трябва OVERRIDE_WIFI_CONFIG,
 * което е само за системни приложения). Ползва се конфигурацията,
 * записана ръчно в Настройки → Hotspot.
 */
object HotspotController {
    private const val TAG = "HotspotController"
    private const val TETHERING_WIFI = 0

    @Volatile
    private var exempted = false

    /** Отключва скритите API (иначе reflection към @SystemApi се блокира). */
    private fun ensureHiddenApiAccess() {
        if (exempted) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            exempted = HiddenApiBypass.addHiddenApiExemptions("Landroid/net/", "Landroid/net/wifi/")
        }
    }

    fun canWriteSettings(context: Context): Boolean = Settings.System.canWrite(context)

    fun isHotspotOn(context: Context): Boolean = try {
        ensureHiddenApiAccess()
        val wm = context.applicationContext.getSystemService(WifiManager::class.java)
        WifiManager::class.java.getMethod("isWifiApEnabled").invoke(wm) as Boolean
    } catch (t: Throwable) {
        Log.w(TAG, "isWifiApEnabled failed", t)
        false
    }

    /**
     * Асинхронно пуска hotspot-а. [onResult] се вика на main thread.
     */
    fun start(context: Context, onResult: (ok: Boolean, message: String) -> Unit) {
        val ctx = context.applicationContext
        if (!canWriteSettings(ctx)) {
            onResult(false, "Липсва разрешение WRITE_SETTINGS (Промяна на системните настройки)")
            return
        }
        try {
            ensureHiddenApiAccess()

            val tm = ctx.getSystemService("tethering") // Context.TETHERING_SERVICE (hidden)
                ?: return onResult(false, "TetheringManager не е наличен")

            val tmClass = Class.forName("android.net.TetheringManager")
            val requestClass = Class.forName("android.net.TetheringManager\$TetheringRequest")
            val builderClass = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
            val callbackClass = Class.forName("android.net.TetheringManager\$StartTetheringCallback")

            val builder = builderClass.getConstructor(Int::class.javaPrimitiveType).newInstance(TETHERING_WIFI)
            val request = builderClass.getMethod("build").invoke(builder)

            val callback = Proxy.newProxyInstance(
                callbackClass.classLoader,
                arrayOf(callbackClass)
            ) { proxy, method, args ->
                when (method.name) {
                    "onTetheringStarted" -> {
                        onResult(true, "Hotspot е пуснат"); null
                    }
                    "onTetheringFailed" -> {
                        val code = args?.getOrNull(0) as? Int ?: -1
                        onResult(false, "Грешка $code: ${errorName(code)}"); null
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "StartTetheringCallbackProxy"
                    else -> null
                }
            }

            tmClass.getMethod("startTethering", requestClass, Executor::class.java, callbackClass)
                .invoke(tm, request, ctx.mainExecutor, callback)
        } catch (t: Throwable) {
            val cause = (t as? InvocationTargetException)?.targetException ?: t
            Log.e(TAG, "startTethering failed", cause)
            onResult(false, cause.toString())
        }
    }

    private fun errorName(code: Int): String = when (code) {
        1 -> "UNKNOWN_IFACE"
        2 -> "SERVICE_UNAVAIL"
        3 -> "UNSUPPORTED"
        4 -> "UNAVAIL_IFACE"
        5 -> "INTERNAL_ERROR"
        6 -> "TETHER_IFACE_ERROR"
        7 -> "UNTETHER_IFACE_ERROR"
        8 -> "ENABLE_FORWARDING_ERROR"
        9 -> "DISABLE_FORWARDING_ERROR"
        10 -> "IFACE_CFG_ERROR"
        11 -> "PROVISIONING_FAILED (операторът изисква проверка)"
        12 -> "DHCPSERVER_ERROR"
        13 -> "ENTITLEMENT_UNKNOWN"
        14 -> "NO_CHANGE_TETHERING_PERMISSION (няма WRITE_SETTINGS / блокирано от устройството)"
        15 -> "NO_ACCESS_TETHERING_PERMISSION"
        16 -> "UNKNOWN_TYPE"
        else -> "неизвестна"
    }
}
