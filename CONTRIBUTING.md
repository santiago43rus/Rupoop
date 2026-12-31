# Участие в разработке Rupoop

Спасибо, что хотите помочь! 🎉

## Как внести вклад

1. **Fork** этого репозитория
2. Создайте ветку для фичи: `git checkout -b feature/my-feature`
3. Внесите изменения и закоммитьте: `git commit -m "Добавил новую фичу"`
4. Запушьте ветку: `git push origin feature/my-feature`
5. Откройте **Pull Request**

## Требования к коду

- **Kotlin** — используйте идиоматический Kotlin
- **Compose** — новые UI-компоненты только на Jetpack Compose (для ТВ — Compose for TV в `tv/`)
- **Совместимость с Android 6.0 (API 23)** — не используйте API 24+ (`java.time.*`, `java.util.Base64`, `Map.computeIfAbsent`, `Files.move`, `NotificationChannel`, `PiP`) без проверок версии или совместимых хелперов (например, `Base64Compat`)
- **Именование** — `camelCase` для функций/переменных, `PascalCase` для классов/composables
- **Комментарии** — на русском или английском, описывайте «почему», а не «что»

## Структура проекта

Подробная схема — в [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). Основные пакеты:

- `screen/` — мобильные и планшетные экраны
- `tv/` — интерфейс для Android TV (пульты D-pad)
- `components/` — переиспользуемые composable-компоненты
- `data/` — модели, контроллеры, рекомендации, настройки и хранилище реестра
- `lan/` — локальная P2P-синхронизация (ECDH P-256, AES-256-GCM, QR)
- `network/` — API-интерфейсы и поисковые движки (Rutube, VK, OK, Lordfilm)
- `parser/` — извлечение прямых видеопотоков из платформ и балансеров
- `player/` — видеоплеер на Media3 (ExoPlayer)
- `service/` — фоновые службы (загрузка, воспроизведение, WorkManager)
- `auth/` — авторизация GitHub и Gist sync
- `util/` — утилиты, `Base64Compat`, `HlsVariantPicker`, `PlaylistSorter`, `PermissionUtils`

## Полезная документация

- [docs/BUILDING.md](docs/BUILDING.md) — сборка и настройка `local.properties`
- [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md) — Android 6–17, TV и Яндекс Станция
- [docs/LAN_SYNC.md](docs/LAN_SYNC.md) — протокол локальной синхронизации
- [docs/PARSERS_AND_SEARCH.md](docs/PARSERS_AND_SEARCH.md) — поиск и парсинг 4 платформ
- [docs/SECURITY.md](docs/SECURITY.md) — модель безопасности

## Проверка перед PR

```bash
# Локальные unit-тесты
./gradlew :app:testDebugUnitTest

# Сборка debug APK
./gradlew :app:assembleDebug

# Проверка NewApi / InlinedApi и lint
./gradlew :app:lintDebug
```

## Баг-репорты и фичи

Используйте шаблоны Issues на GitHub:
- 🐛 **Bug Report** — для багов
- 💡 **Feature Request** — для идей

## Лицензия

Отправляя PR, вы соглашаетесь с лицензией [MIT](LICENSE).
