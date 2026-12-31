# 📡 Локальная синхронизация (LAN Sync)

Rupoop умеет синхронизировать данные пользователя между устройствами (например, телефоном и Android TV) **напрямую по локальной сети без аккаунта GitHub и без облака**.

## Основные компоненты

| Файл | Назначение |
|---|---|
| [LanSyncManager.kt](../app/src/main/java/com/santiago43rus/rupoop/lan/LanSyncManager.kt) | Оркестратор, жизненный цикл сервера (`start`/`stop` в `MainActivity`), проверка разрешения `ACCESS_LOCAL_NETWORK` (API 37+). |
| [LanServer.kt](../app/src/main/java/com/santiago43rus/rupoop/lan/LanServer.kt) | TCP-сервер (активен, пока приложение на экране). Ограничивает число одновременных сессий и неудачных попыток сопряжения. |
| [LanClient.kt](../app/src/main/java/com/santiago43rus/rupoop/lan/LanClient.kt) | TCP-клиент для сопряжения, одноразовой синхронизации (`syncOnce`) и удаления пары (`unpair`). |
| [LanCrypto.kt](../app/src/main/java/com/santiago43rus/rupoop/lan/LanCrypto.kt) | Вся криптография на стандартном `javax.crypto` / `java.security` без Android Keystore и самоподписанных сертификатов. |
| [LanWire.kt](../app/src/main/java/com/santiago43rus/rupoop/lan/LanWire.kt) | Бинарный протокол: 4-байтная длина, 1-байтный тип кадра, полезная нагрузка (до 8 МиБ). |
| [LanModels.kt](../app/src/main/java/com/santiago43rus/rupoop/lan/LanModels.kt) | `LanPeer`, `PairingOffer`, `PairingQr` (парсинг и проверка частных IPv4-диапазонов). |
| [LanPrefs.kt](../app/src/main/java/com/santiago43rus/rupoop/lan/LanPrefs.kt) | Приватные `SharedPreferences` (`rupoop_lan`) с `device_id`, именем и ключами сопряжённых устройств. |
| [LanQrScanner.kt](../app/src/main/java/com/santiago43rus/rupoop/lan/LanQrScanner.kt) | Сканирование QR через CameraX + ZXing. |
| [RegistryMerge.kt](../app/src/main/java/com/santiago43rus/rupoop/lan/RegistryMerge.kt) | Коммутативное и идемпотентное слияние реестров (лайки, «Смотреть позже», история, плейлисты, подписки) с поддержкой надгробий (tombstones). |

## Сопряжение по QR-коду

1. Принимающее устройство (обычно ТВ) генерирует одноразовый 32-байтный ключ `PairingOffer` в оперативной памяти с ограниченным временем жизни и показывает QR-код вида:
   ```text
   rupoop-sync://pair?v=1&id=<32hex>&h=<private-ipv4>&p=<port>&k=<base64url>&n=<name>
   ```
2. `PairingQr.parse()` принимает **только** частные адреса IPv4 (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `169.254.0.0/16`), валидирует длину `id` (32 hex) и ключа (32 байта) и использует API-23-совместимый `Base64Compat`.
3. Поддерживается сканирование встроенной камерой (`LanQrScanner`) и открытие ссылки `rupoop-sync://pair?...` штатной камерой телефона.
4. Клиент и сервер выполняют аутентифицированный обмен `K_PAIR_HELLO` → подтверждение пользователем на экране (`PairDecision`) → `K_PAIR_ACCEPT` / `K_PAIR_REJECT` → `K_PAIR_CONFIRM` → `K_PAIR_DONE` с одноразовой парой ключей **ECDH P-256** (`secp256r1`) и выведением ключей через **HKDF-SHA256** / **HMAC-SHA256**.

## Протокол синхронизации

```text
Client                                        Server
  │── K_SYNC_HELLO (idC, portC, nonceC) ───────▶│
  │◀─ K_SYNC_NONCE (nonceS) ────────────────────│
  │   [HKDF-SHA256 → раздельные ключи c2s/s2c]  │
  │── K_DATA: AES-GCM(T_HASH_REQ) ─────────────▶│
  │◀─ K_DATA: AES-GCM(T_HASH_RESP, hash) ───────│
  │   (если hash совпал — обмен завершается)    │
  │── K_DATA: AES-GCM(T_SYNC_REQ, snapshot) ───▶│
  │◀─ K_DATA: AES-GCM(T_SYNC_RESP, merged) ─────│
  │── K_DATA: AES-GCM(T_BYE) ──────────────────▶│
```

- **Раздельные ключи направлений** (`rupoop-lan-c2s` и `rupoop-lan-s2c`), AAD = `rupoop-lan-data-v1`.
- **Счётчик IV (12 байт)** для AES-256-GCM предотвращает повтор (replay) и перестановку кадров в рамках сессии.
- **Проверка равенства MAC** выполняется в постоянное время (`MessageDigest.isEqual`).
- **Локальные настройки плеера** («Фон», «Только аудио») в синхронизацию **не входят**.

## Ограничения и разрешения

- На **Android 17+ (API 37)** требуется разрешение `ACCESS_LOCAL_NETWORK`; при постоянном отказе открываются системные настройки приложения.
- Сервер выключается при уходе приложения в фон (`MainActivity.onStop()`).
- Устройства должны находиться в одной локальной подсети без изоляции клиентов (AP Isolation).
