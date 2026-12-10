# HotSpotTurnON

Android приложение, което включва Wi‑Fi hotspot-а автоматично след рестарт на телефона, без човешка намеса и без root.

Тествано на Xiaomi 24115RA8EG (HyperOS 3, Android 16).

## Изтегляне

**[⬇ HotSpotTurnON.apk (последна версия)](https://github.com/lamilami/HotSpotTurnON/releases/latest/download/HotSpotTurnON.apk)**

Всички версии са в [Releases](https://github.com/lamilami/HotSpotTurnON/releases). Нужен е Android 13 или по-нов.

При инсталиране на Xiaomi може да се наложи да разрешиш инсталиране от непознати източници за браузъра или файловия мениджър.

## Как работи

Приложението пробва два начина, един след друг:

1. **Директно през системата.** `BootReceiver` получава сигнала за рестарт и вика скрития API `TetheringManager.startTethering`. За целта ползва библиотеката [HiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) и разрешението „Промяна на системните настройки“. На по-стари версии на Android това е достатъчно.
2. **Чрез „Специални възможности“.** На Android 16 / HyperOS системата отказва горния начин на обикновено приложение с грешка 14 (`NO_CHANGE_TETHERING_PERMISSION`). Тогава `HotspotAccessibilityService` отваря **Настройки → Wi‑Fi hotspot**, натиска превключвателя „Portable hotspot“, проверява, че hotspot-ът е тръгнал, и се връща на началния екран.

SSID и паролата не се задават от приложението. Ползва се конфигурацията, въведена ръчно в настройките на телефона.

## Настройка на телефона

1. Инсталирай приложението и го отвори.
2. Натисни **„Дай разрешение“** и разреши **„Промяна на системните настройки“**.
3. Натисни **„Включи услугата (Специални възможности)“** и включи **„HotSpotTurnON автоматично включване“**.
   - На Xiaomi е в Settings → Additional settings → Accessibility → Downloaded apps.
   - Включи **главния превключвател** на услугата, а не „shortcut“ / „Пряк път“. Прекият път само добавя плаващо копче.
   - Ако превключвателят е сив: Settings → Apps → HotSpotTurnON → ⋮ → **„Allow restricted settings“**.
4. Включи **„Включвай след рестарт“**.
5. В настройките на hotspot-а изключи **„Turn off hotspot automatically“**. Иначе системата спира hotspot-а, когато няма свързани устройства.
6. Сложи заключване на екрана **„None“**, без PIN и без „Плъзгане“. Услугите от „Специални възможности“ не тръгват преди първото отключване, а настройките не се отварят върху заключен екран.
7. Натисни **„Пусни сега“** за тест, после рестартирай телефона.

След рестарт, до около минута, екранът светва сам, отварят се настройките на hotspot-а, превключвателят се включва и телефонът се връща на началния екран. Резултатът от последния опит се вижда в приложението на реда „Последен boot“.

## Build

Нужни са JDK 17 или по-нов (тествано с JDK 21) и Android SDK с платформа 37.

```bash
./gradlew assembleDebug                    # Windows: gradlew.bat assembleDebug
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
```

Пътят до Android SDK се задава в `local.properties` (`sdk.dir=...`). Файлът не е в хранилището.

### Release (подписан APK)

Създай `keystore.properties` в главната папка. Той не е в git.

```properties
storeFile=C:/път/до/ключа.jks
storePassword=...
keyAlias=hotspotturnon
keyPassword=...
```

След това пусни `./gradlew assembleRelease`. Резултатът е `app/build/outputs/apk/release/app-release.apk`. Без `keystore.properties` release APK-то се build-ва неподписано.

## Структура

| Файл | Какво прави |
|---|---|
| `BootReceiver.kt` | Получава `LOCKED_BOOT_COMPLETED` / `BOOT_COMPLETED` и пробва директния начин. Ако бъде отказан, оставя работата на услугата. |
| `HotspotController.kt` | Извиква скрития API на `TetheringManager` и проверява дали hotspot-ът е включен. |
| `HotspotAccessibilityService.kt` | Отваря настройките на hotspot-а и натиска превключвателя. Има повторни опити и потвърждава диалози. |
| `MainActivity.kt` | Екран с разрешенията, състоянието на услугата и бутон за ръчно пускане. |
| `Prefs.kt` | Настройките на приложението. Пазят се в хранилище, достъпно и преди отключване. |

## Ограничения

- Телефонът трябва да е **без PIN/парола**. С PIN hotspot-ът тръгва чак след първото ръчно отключване.
- Услугата намира превключвателя по заглавието му („Portable hotspot“ и няколко български варианта). Ако не го намери, натиска най-горния превключвател на екрана. При друг език или друг вид на настройките може да се наложи да добавиш заглавието в `HOTSPOT_TITLES` в `HotspotAccessibilityService.kt`.
- Ако операторът изисква проверка, преди да разреши споделяне на интернет (entitlement), системата може да откаже hotspot-а и при натиснат превключвател.
