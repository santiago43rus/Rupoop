# 🛠️ Сборка и настройка Rupoop

Инструкция по локальной сборке, конфигурации ключей и автоматизированной публикации релизов.

## 📋 Требования

- **Android Studio:** актуальная версия (поддерживающая AGP 9 / Gradle 9.x)
- **JDK:** 17+ (в проекте `compileOptions` / `sourceCompatibility = JavaVersion.VERSION_11`)
- **Android SDK:** `compileSdk = 37`, `targetSdk = 37`
- **Min SDK:** `23` (Android 6.0 Marshmallow)

## 🚀 Локальная сборка

### 1. Клонирование

```bash
git clone https://github.com/santiago43rus/Rupoop.git
cd Rupoop

# Для сборки стабильного релиза переключитесь на последний тег:
git checkout $(git describe --tags "$(git rev-list --tags --max-count=1)")
```

### 2. Конфигурация и запуск Gradle

```bash
cp local.properties.example local.properties
# Заполните необходимые значения в local.properties

# Сборка Debug APK
./gradlew :app:assembleDebug

# Локальные unit-тесты
./gradlew :app:testDebugUnitTest

# Статический анализ Android Lint (debug)
./gradlew :app:lintDebug

# Сборка подписанного Release APK (требуется keystore и пароли)
./gradlew :app:assembleRelease
```

Артефакты сборки:
- Debug: `app/build/outputs/apk/debug/Rupoop-vX.X.X-debug.apk`
- Release: `app/build/outputs/apk/release/Rupoop-vX.X.X-release.apk`

> **Примечание:** в `app/build.gradle.kts` настроен `unitTests.isReturnDefaultValues = true`. Для кода, который должен работать и на API 23, и в JVM unit-тестах без Robolectric, используйте [Base64Compat.kt](../app/src/main/java/com/santiago43rus/rupoop/util/Base64Compat.kt) вместо `android.util.Base64` / `java.util.Base64`.

---

## 🔐 Настройка `local.properties`

Файл `local.properties` добавлен в `.gitignore` и не попадает в репозиторий.

| Переменная | Обязательна | Описание |
|---|---|---|
| `sdk.dir` | Да | Путь к локальному Android SDK |
| `GH_CLIENT_ID` | Для входа через GitHub | Client ID созданного GitHub OAuth App (`callback URL: rupoop://auth`) |
| `PROXY_URL` | Для входа через GitHub | URL Cloudflare Worker ([`server/index.js`](../server/index.js)) |
| `DONATE_URL` | Нет | Ссылка на страницу поддержки (если пустая — кнопка скрывается) |
| `KEYSTORE_PASSWORD` | Для Release | Пароль хранилища ключей |
| `KEY_ALIAS` | Для Release | Алиас ключа подписи |
| `KEY_PASSWORD` | Для Release | Пароль ключа подписи |

> `GH_CLIENT_SECRET` **не должен** встраиваться в APK. Он задаётся только в секретах Cloudflare Worker (см. [SECURITY.md](SECURITY.md)).

### Подпись релизного APK

`signingConfigs.release` ищет файл ключа по следующим путям (первый найденный):
1. `app/keystore.jks`
2. `keystore.jks`
3. `rupoop-key`
4. `app/rupoop-key`

---

## ⚙️ CI/CD (GitHub Actions)

Workflow `.github/workflows/build.yml` собирает проект и при пуше тега (`v*`) публикует релиз в GitHub Releases.

Необходимые секреты репозитория (**Settings → Secrets and variables → Actions**):
- `GH_CLIENT_ID`
- `PROXY_URL`
- `DONATE_URL`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`
- `KEYSTORE_BASE64` (результат `base64 -w 0 keystore.jks`)

---

## 🌐 Сервер авторизации (Cloudflare Worker)

Воркер в [`server/index.js`](../server/index.js) используется **только** для OAuth / Device Flow:
- `POST /auth/token` — обмен `code` на `access_token` (добавляет `GH_CLIENT_SECRET` на стороне сервера)
- `POST /auth/device/code` — запрос кода устройства для Android TV
- `POST /auth/device/token` — опрос токена в Device Flow

Запросы к GitHub Gist и профилю пользователя идут из приложения напрямую на `api.github.com`. Подробнее — в [SECURITY.md](SECURITY.md).
