package com.lami.hotspotturnon

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lami.hotspotturnon.ui.theme.HotSpotTurnONTheme

class MainActivity : ComponentActivity() {

    private var canWrite by mutableStateOf(false)
    private var a11yOn by mutableStateOf(false)
    private var hotspotOn by mutableStateOf(false)
    private var autoStart by mutableStateOf(false)
    private var lastMessage by mutableStateOf("")
    private var lastBoot by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HotSpotTurnONTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .padding(innerPadding)
                            .padding(16.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Hotspot автостарт", style = MaterialTheme.typography.headlineSmall)

                        Text("Разрешение „Промяна на системните настройки“: " + if (canWrite) "ДА" else "НЕ")
                        if (!canWrite) {
                            Button(onClick = ::openWriteSettings) { Text("Дай разрешение") }
                        }

                        Text("Услуга „Специални възможности“: " + if (a11yOn) "ВКЛЮЧЕНА" else "НЕ")
                        if (!a11yOn) {
                            Button(onClick = ::openAccessibilitySettings) {
                                Text("Включи услугата (Специални възможности)")
                            }
                        }

                        Text("Hotspot сега: " + if (hotspotOn) "ВКЛЮЧЕН" else "изключен")

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Включвай след рестарт", modifier = Modifier.weight(1f))
                            Switch(
                                checked = autoStart,
                                onCheckedChange = {
                                    autoStart = it
                                    Prefs.setAutoStart(this@MainActivity, it)
                                }
                            )
                        }

                        Row {
                            Button(onClick = ::startNow, enabled = canWrite || a11yOn) { Text("Пусни сега") }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = ::refresh) { Text("Обнови") }
                        }

                        OutlinedButton(onClick = ::openHotspotSettings) {
                            Text("SSID / парола (системни настройки)")
                        }

                        if (lastMessage.isNotEmpty()) Text("Резултат: $lastMessage")
                        if (lastBoot.isNotEmpty()) Text("Последен boot: $lastBoot")

                        Text(
                            "SSID и паролата се задават ръчно в Настройки → Hotspot. " +
                                "Изключете там и „Автоматично изключване на hotspot“, " +
                                "иначе системата го спира, когато няма свързани устройства.\n\n" +
                                "Ако системата откаже директното пускане, услугата от " +
                                "„Специални възможности“ отваря настройките и натиска " +
                                "превключвателя. Тя работи само след отключване, затова " +
                                "заключването на екрана трябва да е „Няма“ (без PIN).",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        canWrite = HotspotController.canWriteSettings(this)
        a11yOn = HotspotAccessibilityService.isEnabled(this)
        hotspotOn = HotspotController.isHotspotOn(this)
        autoStart = Prefs.isAutoStart(this)
        lastBoot = Prefs.lastBootResult(this)
    }

    private fun startNow() {
        lastMessage = "Пускане…"
        HotspotController.start(this) { ok, msg ->
            val service = HotspotAccessibilityService.instance
            if (!ok && service != null) {
                lastMessage = "Директно: $msg → натискам превключвателя в Настройки…"
                HotspotAccessibilityService.lastListener = { result ->
                    lastMessage = result
                    hotspotOn = HotspotController.isHotspotOn(this)
                }
                service.turnOn("ръчно")
                return@start
            }
            lastMessage = msg
            hotspotOn = HotspotController.isHotspotOn(this)
        }
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun openWriteSettings() {
        startActivity(
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))
        )
    }

    private fun openHotspotSettings() {
        val tether = Intent().setClassName("com.android.settings", "com.android.settings.TetherSettings")
        try {
            startActivity(tether)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        } catch (_: SecurityException) {
            startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        }
    }
}
