# 📱 Совместимость: Android 6–17, Android TV и Яндекс Станция

Rupoop поддерживает **Android 6.0 (API 23) – Android 17 (API 37)**, включая телефоны, планшеты, Android TV и устройства без Google Mobile Services (GMS).

## Матрица версий Android

| Версия / API | Статус | Особенности и ограничения |
|---|---|---|
| Android 6.0 (API 23) | Поддерживается (`minSdk = 23`) | Нет PiP, нет `NotificationChannel`, используется legacy `stopForeground(Boolean)`. `android:networkSecurityConfig` игнорируется системой (см. примечание ниже). |
| Android 7.0–7.1 (API 24–25) | Поддерживается | Читается `res/xml/network_security_config.xml` (доверие к системным CA + `ISRG Root X1`). PiP недоступен. |
| Android 8.0–8.1 (API 26–27) | Поддерживается | Работают `NotificationChannel`, PiP (`PictureInPictureParams`, `RemoteAction`) и атомарное перемещение `Files.move`. |
| Android 9–11 (API 28–30) | Поддерживается | Учитывается `layoutInDisplayCutoutMode` для экранов с вырезами. |
| Android 12–16 (API 31–36) | Поддерживается | Работает `setAutoEnterEnabled` для PiP, гранулярные медиа-разрешения (`READ_MEDIA_*`), `POST_NOTIFICATIONS`. |
| Android 17 (API 37) | Целевая (`targetSdk = 37`) | Для LAN-синхронизации запрашивается runtime-разрешение `android.permission.ACCESS_LOCAL_NETWORK`. |

## Graceful degradation функций

| Функция | Требование | Поведение при отсутствии |
|---|---|---|
| Картинка в картинке (PiP) | Android 8.0+ (API 26) | Кнопка PiP в плеере скрывается; переключатель в настройках отключён с пояснением «Недоступно на Android ниже 8.0». |
| Голосовой поиск | Доступный системный `SpeechRecognizer` | Проверка `isRecognitionAvailable(context)` и `runCatching`; приложение не падает на устройствах без GMS. |
| Каналы уведомлений | Android 8.0+ (API 26) | `createNotificationChannel()` пропускается на API < 26; уведомления отображаются без каналов. |
| Вырезы экрана (Display Cutout) | Android 9.0+ (API 28) | `layoutInDisplayCutoutMode` устанавливается только при `SDK_INT >= P`. |
| Атомарная запись `user_registry.json` | Android 8.0+ (API 26) | На API 23–25 используется `tmp.renameTo(registryFile)` с fallback на `copyTo(..., overwrite = true)`. |
| Локальные API Java 8+ | Замена в коде | Вместо `java.util.Base64`, `java.time.*`, `Map.computeIfAbsent`, `ConcurrentHashMap.compute` используются API-23-совместимые реализации (`Base64Compat`, `ThreadLocal<SimpleDateFormat>`, `get`/`putIfAbsent`, `synchronized`). |
| Определение TV-режима | `FEATURE_LEANBACK`, `UI_MODE_TYPE_TELEVISION` или `!FEATURE_TOUCHSCREEN` | Fallback по отсутствию тачскрина позволяет автоматически открывать `TvRoot` на приставках и ТВ-прошивках без объявленного `FEATURE_LEANBACK`. |

## Яндекс Станция и устройства без GMS

### Что учтено в приложении
1. **Понижен `minSdk` с 28 до 23** — APK может устанавливаться на старые сборки YaOS / Android 6.0.
2. **Автоматический fallback TV-режима** — `Context.isTv()` активирует интерфейс для пульта (`TvRoot`), если устройство не имеет сенсорного экрана (`!FEATURE_TOUCHSCREEN`).
3. **Безопасная инициализация `SpeechRecognizer`** — отсутствие Google-сервисов не приводит к падению в верхней панели поиска.
4. **Сертификат `ISRG Root X1` (`res/raw/isrg_root_x1.pem`)** — подключён через `res/xml/network_security_config.xml` для доверия к цепочкам Let's Encrypt на старых прошивках.

> [!NOTE]
> Платформенный атрибут `android:networkSecurityConfig` поддерживается начиная с **Android 7.0 (API 24)**. На непатченном **Android 6.0 (API 23)** система его игнорирует — для полной поддержки Let's Encrypt на API 23 потребуется программная настройка `SSLContext`/`TrustManager` в HTTP-клиентах.

### Известные внешние ограничения старых приставок
- На прошивках без системного браузера/Custom Tabs мобильный OAuth через AppAuth недоступен (для TV-режима используется Device Flow с кодом устройства).
- На слабых аппаратных декодерах (Amlogic/Rockchip) старт некоторых HLS-потоков может занимать больше времени или зависеть от доступных кодеков устройства.
