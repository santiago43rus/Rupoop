# 🏗️ Архитектура Rupoop

Проект построен на **Kotlin**, **Jetpack Compose**, **Material 3**, **Compose for TV** и **Media3 (ExoPlayer)** с разделением ответственности по пакетам и делегированием внутри [AppViewModel](class://com.santiago43rus.rupoop.AppViewModel).

## Слои и поток данных

```text
UI (Compose / Compose for TV)
  ├── screen/*          (мобильный и планшетный интерфейс)
  ├── components/*      (общие UI-компоненты)
  └── tv/*              (интерфейс для Android TV и пультов D-pad)
        │
        ▼
State & Orchestration
  ├── AppViewModel.kt / AppViewModelActions.kt / AppViewModelDelegates.kt
  ├── data/NavigationController.kt
  ├── data/SearchController.kt
  ├── data/ContentFeedController.kt
  ├── player/PlaybackController*.kt
  └── auth/AuthController.kt
        │
        ▼
Domain / Data / Sync / Networking
  ├── data/             (модели, реестр, настройки, рекомендации, бэкапы)
  ├── auth/             (GitHub OAuth / Device Flow, GistSyncManager)
  ├── lan/              (локальная P2P-синхронизация с E2E-шифрованием)
  ├── network/          (API-интерфейсы и поисковые движки 4 платформ)
  ├── parser/           (извлечение прямых HLS/MP4 потоков и субтитров/дорожек)
  └── service/          (Foreground-сервисы воспроизведения/загрузки, WorkManager)
```

- **Переключение Mobile / TV** выполняется в [MainActivity.kt](../app/src/main/java/com/santiago43rus/rupoop/MainActivity.kt) через `Context.isTv()` (проверяются `FEATURE_LEANBACK`, `UI_MODE_TYPE_TELEVISION` и fallback `!hasSystemFeature(FEATURE_TOUCHSCREEN)`).
- **Локальные настройки плеера** (`backgroundPlaybackEnabled`, `audioOnlyMode`) хранятся только на устройстве в `SettingsManager` (`SharedPreferences`) и не синхронизируются через GitHub Gist или LAN.
- **Фоновая служба воспроизведения** (`PlaybackService`) запускается только когда пользователь явно включил режим «Фон» (`isBackgroundPlaybackEnabled`). При ошибке воспроизведения `closePlayerOnError()` останавливает ExoPlayer, очищает медиаэлементы, отменяет корутины загрузки и синхронно закрывает миниплеер и службу.

## Структура пакетов

```text
app/src/main/java/com/santiago43rus/rupoop/
├── MainActivity.kt               # Точка входа, deep links, PiP, выбор Mobile/TV, локальная сеть
├── RupoopApplication.kt          # Инициализация Coil и периодической синхронизации WorkManager
├── RutubeApp.kt                  # Корневой Composable (Scaffold, BottomBar, миниплеер, оверлеи)
├── AppViewModel.kt               # Главный ViewModel и координатор контроллеров
├── AppViewModelActions.kt        # Расширения действий пользователя (подписки, плейлисты, лайки)
├── AppViewModelDelegates.kt      # Делегирование свойств и методов контроллеров
├── auth/
│   ├── AuthController.kt         # Управление процессом входа/выхода (OAuth и Device Flow)
│   ├── GitHubAuthManager.kt      # Интеграция AppAuth и вызовы auth-эндпоинтов прокси
│   └── GistSyncManager.kt        # Синхронизация UserRegistry с приватным GitHub Gist
├── components/
│   ├── AppTopBar.kt              # Верхняя панель (поиск, безопасный голосовой ввод, профиль)
│   ├── Dialogs.kt                # Диалоги плейлистов, подтверждений и донатов
│   ├── DownloadCard.kt           # Карточка отдельной загрузки с прогрессом
│   ├── DownloadComponents.kt     # Экраны и элементы управления загрузками
│   ├── LibraryComponents.kt      # Элементы разделов библиотеки
│   ├── PlaceholderViews.kt       # Заглушки пустых и ошибочных состояний
│   ├── VideoCardItem.kt          # Адаптивная карточка видео с контекстным меню
│   ├── VideoDetailsScreen.kt     # Детали видео, лайки, автор, переключение режимов под плеером
│   └── VideoListScreen.kt        # Списки видео (история, «Смотреть позже», плейлисты)
├── data/
│   ├── BackupManager.kt          # Экспорт и импорт резервных копий JSON без аккаунта
│   ├── ContentFeedController.kt  # Главная лента, подписки, каналы и плейлисты авторов
│   ├── DownloadIndexer.kt        # Индексация скачанных медиафайлов на устройстве
│   ├── DownloadTracker.kt        # Состояние активных и завершённых загрузок
│   ├── MainFeedRecommendationStrategy.kt    # Персонализированная главная лента
│   ├── Models.kt                 # UserRegistry, SearchResult, Author, Playlist, AppSettings
│   ├── NavigationController.kt   # Навигация по вкладкам и экранам библиотеки
│   ├── RecommendationUtils.kt    # Общие утилиты рекомендательной системы
│   ├── RelatedVideoRecommendationStrategy.kt # Поиск похожих видео и следующих серий/сиквелов
│   ├── SearchController.kt       # Поиск по 4 платформам, фильтры, сортировка, история запросов
│   ├── SequelPredictor.kt        # Парсинг и предсказание номеров сезонов, серий и частей
│   ├── SettingsManager.kt        # Локальные настройки приложения (SharedPreferences)
│   ├── TagWeightCalculator.kt    # Веса тегов для персонализации рекомендаций
│   └── UserRegistryManager.kt    # Локальное хранилище и слияние реестра (атомарная запись)
├── lan/
│   ├── AppRegistryAccess.kt      # Мост между LAN-слоем и UserRegistryManager
│   ├── LanClient.kt              # TCP-клиент сопряжения и синхронизации
│   ├── LanCrypto.kt              # ECDH P-256, HKDF-SHA256, HMAC-SHA256, AES-256-GCM
│   ├── LanModels.kt              # Модели LanPeer, PairingOffer, PairingQr
│   ├── LanPrefs.kt               # Хранение идентификатора устройства и сопряжённых узлов
│   ├── LanQrScanner.kt           # Сканер QR-кодов на базе CameraX и ZXing
│   ├── LanServer.kt              # Локальный TCP-сервер (активен, пока приложение на экране)
│   ├── LanSyncManager.kt         # Оркестратор LAN-синхронизации и разрешений Android 17+
│   ├── LanWire.kt                # Бинарное кадрирование и кодеки ByteWriter/ByteReader
│   └── RegistryMerge.kt          # Детерминированное CRDT-подобное слияние с надгробиями
├── network/
│   ├── ApiInterfaces.kt          # Retrofit-интерфейсы для Rutube, GitHub и Gist
│   ├── LordfilmSearchEngine.kt   # Поиск по DLE-зеркалам Lordfilm с оценкой здоровья зеркал
│   ├── NetworkMonitor.kt         # Проверка доступности сети
│   ├── OkSearchEngine.kt         # Поиск по видео и каналам Одноклассников (OK.ru)
│   ├── PlatformVideoSearchEngine.kt # Общий интерфейс и резолвер движков платформ
│   ├── RetrofitClient.kt         # Конфигурация Retrofit, OkHttp и kotlinx.serialization
│   ├── SearchHttpClient.kt       # Общий пул соединений OkHttp и отменяемые запросы
│   └── VkSearchEngine.kt         # Поиск по видео, стримам и каналам ВКонтакте
├── parser/
│   ├── JsPackerUnpacker.kt       # Деобфускатор Dean Edwards JS Packer
│   ├── OkVideoParser.kt          # Парсер потоков OK.ru
│   ├── ParsedVideo.kt            # Унифицированная модель медиапотока и аудиодорожек
│   ├── UnifiedWebVideoParser.kt  # Парсер iframe и балансеров (Lordfilm, Collaps, ShizaHD и др.)
│   ├── UniversalVideoParser.kt   # Маршрутизатор URL по платформам и прямым ссылкам
│   └── VkVideoParser.kt          # Парсер потоков VK Видео и VK Live
├── player/
│   ├── ControlsOverlay.kt        # Кнопки и элементы управления поверх видео
│   ├── MoreVideosOverlay.kt      # Оверлей «Ещё видео» поверх полноэкранного плеера
│   ├── PlaybackController.kt     # Главный контроллер ExoPlayer и обработка ошибок
│   ├── PlaybackControllerLocal.kt    # Воспроизведение локальных скачанных файлов
│   ├── PlaybackControllerService.kt  # Связь с PlaybackService и локальным состоянием режимов
│   ├── PlayerHelperComponents.kt # Выбор качества, миниплеер, форматирование времени
│   ├── PlayerOverlayComponents.kt    # Жесты, анимация перемотки, индикатор скорости
│   └── VideoPlayerComponents.kt  # Контейнер PlayerView и жесты управления
├── screen/
│   ├── AuthorScreen.kt           # Страница канала (видео, плейлисты, описание)
│   ├── HiddenVideosScreen.kt     # Управление скрытыми и дизлайкнутыми видео
│   ├── LanSyncSection.kt         # Настройки LAN-синхронизации на телефоне
│   ├── LibraryContent.kt         # Экран «Библиотека»
│   ├── MainFeedScreen.kt         # Главная лента с категориями
│   ├── RelatedVideosList.kt      # Похожие видео под плеером
│   ├── RutubeAppOverlays.kt      # Координатор модальных оверлеев и диалогов
│   ├── RutubeBottomBar.kt        # Нижняя панель навигации
│   ├── RutubePlayerContainer.kt  # Плеер с анимацией сворачивания в миниплеер (в т.ч. поверх настроек)
│   ├── SearchOverlay.kt          # Результаты поиска и меню «Сортировка» / «Фильтры»
│   ├── SearchSuggestionsOverlay.kt   # Подсказки и прокручиваемая история поиска над клавиатурой
│   ├── SettingsScreen.kt         # Экран настроек (с отступом под миниплеер)
│   ├── SettingsSections.kt       # Вспомогательные секции настроек
│   └── SubscriptionsScreen.kt    # Экран подписок
├── service/
│   ├── DownloadService.kt        # Foreground-служба загрузок с очередью и паузой/возобновлением
│   ├── DownloadServiceNotifications.kt # Уведомления загрузок (API 23+ и генерации состояний)
│   ├── DownloadTask.kt           # Загрузка HLS-сегментов и извлечение аудио
│   ├── PlaybackService.kt        # MediaSessionService для фонового воспроизведения
│   └── SyncWorker.kt             # Периодическая синхронизация с Gist (WorkManager)
├── theme/
│   ├── Color.kt
│   ├── Theme.kt
│   └── Type.kt
├── tv/
│   ├── TvRoot.kt                 # Корневой экран Android TV и боковая навигация
│   ├── components/               # Карточки, строки, вкладки, меню и диалоги для пульта
│   ├── home/TvHomeScreen.kt
│   ├── library/TvLibraryScreen.kt
│   ├── player/                   # Полноэкранный TV-плеер, оверлей, инфопанель, настройки
│   ├── search/TvSearchScreen.kt  # TV-поиск с D-pad меню «Сортировка» и «Фильтры»
│   ├── settings/                 # TV-настройки, LAN-секция и вход по Device Flow
│   ├── subscriptions/            # TV-подписки и экран автора
│   └── theme/TvTheme.kt
└── util/
    ├── Base64Compat.kt           # Чистая Kotlin-реализация Base64 (API 23+ и JVM unit-тесты)
    ├── FormatterExtensions.kt    # Форматирование просмотров, длительности, размеров и дат
    ├── HlsVariantPicker.kt       # Разбор HLS master playlist и выбор вариантов качества
    ├── HtmlTextUtils.kt          # Декодирование HTML-сущностей и очистка текста
    ├── PermissionUtils.kt        # Проверки runtime-разрешений и перехода в настройки
    ├── PlaylistSorter.kt         # Сортировка видео внутри пользовательских плейлистов
    └── Utils.kt                  # isTv(), isPipSupported(), системные панели, QR, кеш
```

## Смежные документы

- [BUILDING.md](BUILDING.md) — сборка, `local.properties`, подпись APK и CI/CD
- [COMPATIBILITY.md](COMPATIBILITY.md) — Android 6–17, Android TV и Яндекс Станция
- [LAN_SYNC.md](LAN_SYNC.md) — протокол и криптография локальной синхронизации
- [PARSERS_AND_SEARCH.md](PARSERS_AND_SEARCH.md) — поиск и парсинг 4 видеоплатформ
- [SECURITY.md](SECURITY.md) — модель безопасности авторизации, Gist и LAN
