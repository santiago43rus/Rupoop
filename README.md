# 🎬 Rupoop — Мультиплатформенный видеоклиент без рекламы (Rutube, VK, OK, Lordfilm)

<p align="center">
  <img src="app/src/main/ic_launcher-playstore.png" width="128" alt="Rupoop Logo"/>
</p>

<p align="center">
  <a href="https://github.com/santiago43rus/Rupoop/actions/workflows/build.yml"><img src="https://github.com/santiago43rus/Rupoop/actions/workflows/build.yml/badge.svg" alt="Build Status"/></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-blue.svg" alt="License: MIT"/></a>
  <a href="https://github.com/santiago43rus/Rupoop/releases"><img src="https://img.shields.io/github/v/release/santiago43rus/Rupoop?include_prereleases" alt="Release"/></a>
  <img src="https://img.shields.io/badge/Android-6.0%2B%20(API%2023)-3DDC84.svg" alt="Android 6.0+"/>
</p>

Быстрый, современный Android-клиент для бесплатного просмотра видео, стримов и фильмов **без рекламы** из **Rutube**, **ВКонтакте (VK Видео)**, **Одноклассников (OK.ru)** и **Lordfilm** с интерфейсом в стиле YouTube. Поддерживает **телефоны, планшеты и Android TV**, написан на Kotlin с Jetpack Compose, Material 3, Compose for TV и Media3 (ExoPlayer).

---

## ✨ Возможности

- 🎥 **Видеоплеер** — ExoPlayer (Media3) с HLS, выбор качества, жесты (двойной тап, long press 2x), режим **«Только аудио»** и **«Фон»** (локально сохраняются на устройстве).
- 🖼️ **Картинка в картинке (PiP)** — плавающее окно на Android 8.0+ с кнопками управления.
- 📺 **Android TV** — отдельный интерфейс для пульта D-pad, вход через GitHub Device Flow, автоматический fallback при отсутствии тачскрина.
- 🎬 **4 платформы и умные сиквелы** — Rutube, VK Видео, Одноклассники и Lordfilm с алгоритмом поиска следующих серий, сезонов и частей фильмов.
- 🔍 **Поиск и фильтры** — текстовый и безопасный голосовой ввод (с защитой от отсутствия GMS), поиск по каналам и трансляциям, отдельные меню **«Сортировка»** и **«Фильтры»** в стиле YouTube.
- 🏠 **Главная и скрытие контента** — персонализированные рекомендации; скрытые и дизлайкнутые видео удаляются из лент и поиска в реальном времени.
- 📚 **Библиотека и скачивание** — история, лайки, «Смотреть позже», плейлисты с сортировкой и перестановкой, фоновая загрузка видео и аудиодорожек.
- 📡 **Локальная синхронизация (LAN Sync)** — P2P-синхронизация между телефоном и ТВ в одной Wi-Fi сети по QR-коду с E2E-шифрованием (ECDH P-256 + AES-256-GCM), без аккаунта.
- 🔄 **Синхронизация через GitHub Gist и перенос без аккаунта** — автоматический бэкап в приватный Gist и ручной экспорт/импорт JSON.
- 🌙 **Темы и иконки** — тёмная, светлая, переключение иконки приложения, пасхалки.
- 📢 **Telegram-канал** — [t.me/rupoopapp](https://t.me/rupoopapp) (тестовые и бета-сборки).

---

## 📸 Скриншоты

<p align="center">
  <img src="screenshots/screenshot_1.jpeg" width="18%" alt="Главная лента"/>
  <img src="screenshots/screenshot_2.jpeg" width="18%" alt="Поиск"/>
  <img src="screenshots/screenshot_3.jpeg" width="18%" alt="Видеоплеер и детали"/>
  <img src="screenshots/screenshot_4.jpeg" width="18%" alt="Выбор серий и сезонов"/>
  <img src="screenshots/screenshot_5.jpeg" width="18%" alt="Библиотека и настройки"/>
</p>

<p align="center">
  <img src="screenshots/screenshot_player_landscape.jpeg" width="80%" alt="Полноэкранный плеер и режим PiP"/>
</p>

---

## 📚 Документация

| Документ | Содержание |
|---|---|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Архитектура, слои и полная структура пакетов (включая `lan/` и `tv/`) |
| [docs/BUILDING.md](docs/BUILDING.md) | Требования (`minSdk = 23`, `targetSdk = 37`), `local.properties`, подпись APK и CI/CD |
| [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md) | Матрица совместимости: Android 6–17, Android TV, Яндекс Станция и graceful degradation |
| [docs/LAN_SYNC.md](docs/LAN_SYNC.md) | Протокол и криптография локальной синхронизации по QR |
| [docs/PARSERS_AND_SEARCH.md](docs/PARSERS_AND_SEARCH.md) | Поисковые движки, фильтры, сортировка и парсеры видеопотоков 4 платформ |
| [docs/SECURITY.md](docs/SECURITY.md) | Модель безопасности GitHub OAuth / Device Flow, Gist, резервных копий и LAN |
| [CHANGELOG.md](CHANGELOG.md) | История релизов |

---

## 🌐 Сервер авторизации (Cloudflare Worker)

Для обмена OAuth-кода на токен GitHub без хранения `Client Secret` в клиенте используется легковесный воркер Cloudflare ([`server/index.js`](server/index.js)). Запросы к данным и Gists выполняются приложением напрямую.

---

## 🤝 Участие в разработке

Подробности — в [CONTRIBUTING.md](CONTRIBUTING.md).

## 💝 Поддержать

- 💳 [**CloudTips** — быстрый перевод](https://pay.cloudtips.ru/p/1988b19b)

## 📄 Лицензия

[MIT License](LICENSE) © 2026 santiago43rus
