# 🔎 Поиск и парсинг видеоплатформ

Rupoop объединяет поиск и воспроизведение видео из **4 платформ**: **Rutube**, **VK Видео**, **Одноклассники (OK.ru)** и **Lordfilm**.

## Общая HTTP-инфраструктура

[SearchHttpClient.kt](../app/src/main/java/com/santiago43rus/rupoop/network/SearchHttpClient.kt) предоставляет единый `ConnectionPool` и `Dispatcher` (HTTP/2 мультиплексирование, переиспользование TLS-сессий, отмена сокета через `Call.cancel()` при отмене корутины) для поисковых движков и парсеров.

## Поисковые движки (`network/`)

| Платформа | Файл | Механизм |
|---|---|---|
| Rutube | [ApiInterfaces.kt](../app/src/main/java/com/santiago43rus/rupoop/network/ApiInterfaces.kt) | Официальное JSON REST API через Retrofit |
| VK Видео | [VkSearchEngine.kt](../app/src/main/java/com/santiago43rus/rupoop/network/VkSearchEngine.kt) | Запросы к `al_video.php`, поддержка видео, трансляций (`VK_LIVE_FLAG`) и каналов |
| Одноклассники | [OkSearchEngine.kt](../app/src/main/java/com/santiago43rus/rupoop/network/OkSearchEngine.kt) | Разбор HTML и `data-props` выдачи, поддержка страниц каналов |
| Lordfilm | [LordfilmSearchEngine.kt](../app/src/main/java/com/santiago43rus/rupoop/network/LordfilmSearchEngine.kt) | Поиск по списку DLE-зеркал с трекингом задержки и временной блокировкой недоступных зеркал (`mirrorHealth`) |

Абстракция [PlatformVideoSearchEngine.kt](../app/src/main/java/com/santiago43rus/rupoop/network/PlatformVideoSearchEngine.kt) используется рекомендательной системой ([RelatedVideoRecommendationStrategy.kt](../app/src/main/java/com/santiago43rus/rupoop/data/RelatedVideoRecommendationStrategy.kt)) и [SequelPredictor.kt](../app/src/main/java/com/santiago43rus/rupoop/data/SequelPredictor.kt) для поиска следующих серий, сезонов и частей фильмов.

## Фильтры и сортировка поиска

- В верхней полосе выбирается источник (`Все`, `Rutube`, `ВКонтакте`, `Одноклассники`, `Lordfilm`).
- На **телефоне/планшете** ([SearchOverlay.kt](../app/src/main/java/com/santiago43rus/rupoop/screen/SearchOverlay.kt)) **«Сортировка»** (`SearchSortOption`) и **«Фильтры»** (`SearchStreamFilter`, `SearchDurationFilter`, сброс) открываются в отдельных `ModalBottomSheet` в стиле YouTube.
- На **Android TV** ([TvSearchScreen.kt](../app/src/main/java/com/santiago43rus/rupoop/tv/search/TvSearchScreen.kt)) те же действия вынесены в отдельные D-pad-диалоги.
- История поиска и подсказки ([SearchSuggestionsOverlay.kt](../app/src/main/java/com/santiago43rus/rupoop/screen/SearchSuggestionsOverlay.kt)) учитывают отступы клавиатуры (`imePadding()`) и навигационной панели (`navigationBarsPadding()`).

## Парсеры потоков (`parser/`)

[UniversalVideoParser.kt](../app/src/main/java/com/santiago43rus/rupoop/parser/UniversalVideoParser.kt) определяет тип URL и направляет разбор в нужный парсер, возвращая [ParsedVideo](../app/src/main/java/com/santiago43rus/rupoop/parser/ParsedVideo.kt):

- **Rutube** — прямое получение HLS/MP4 из API.
- **VK Видео / VK Live** — [VkVideoParser.kt](../app/src/main/java/com/santiago43rus/rupoop/parser/VkVideoParser.kt).
- **Одноклассники** — [OkVideoParser.kt](../app/src/main/java/com/santiago43rus/rupoop/parser/OkVideoParser.kt).
- **Веб-страницы, iframe и балансеры** (включая Lordfilm, Collaps, ShizaHD и др.) — [UnifiedWebVideoParser.kt](../app/src/main/java/com/santiago43rus/rupoop/parser/UnifiedWebVideoParser.kt) с деобфускацией Dean Edwards Packer ([JsPackerUnpacker.kt](../app/src/main/java/com/santiago43rus/rupoop/parser/JsPackerUnpacker.kt)) и декодированием Base64 через `Base64Compat`.
- **Прямые `.m3u8` / `.mp4` ссылки** — передаются в ExoPlayer напрямую.

Для выбора доступных разрешений HLS используется [HlsVariantPicker.kt](../app/src/main/java/com/santiago43rus/rupoop/util/HlsVariantPicker.kt).

## Совместимость с Android 6.0 (API 23)

- Форматирование дат в `VkSearchEngine` и `OkSearchEngine` использует потокобезопасный `ThreadLocal<SimpleDateFormat>` (UTC) вместо `java.time.*` (API 26).
- Кеш скомпилированных `Pattern` и cookies в `SearchHttpClient`, `OkVideoParser`, `VkVideoParser`, `UnifiedWebVideoParser` не использует `Map.computeIfAbsent` (API 24).
- Отслеживание здоровья зеркал в `LordfilmSearchEngine` использует `synchronized(mirrorHealth)` вместо `ConcurrentHashMap.compute` (API 24).
