# Musify

Self-hosted музыкальный сервер и Android-клиент для стриминга и локальной синхронизации коллекции с NAS.

## Возможности

- Стриминг и скачивание исходных файлов без перекодирования.
- FLAC, MP3, AAC, M4A/MP4, OGG, Opus и WAV.
- Каталог исполнителей, альбомов и треков, поиск и фоновое воспроизведение.
- Полная или выборочная синхронизация по альбомам и директориям.
- Веб-панель со статистикой хранилища и управлением сканированием.
- JWT access/refresh-токены, защищённое хранение refresh-токена в Android.
- Проверка SHA-256, Range-запросы и продолжение прерванных загрузок.
- Автопоиск обложек по исполнителю и альбому через MusicBrainz/Cover Art Archive, iTunes и опциональный Brave Image Search.
- Локальные и сгенерированные обложки, повторные попытки поиска и офлайн-синхронизация изображений с Android.
- Ручной выбор спорных обложек в веб-панели с превью кандидатов и закреплением результата за альбомом.

## Структура

- `app/` — Android-клиент на Kotlin, Jetpack Compose и Media3.
- `server/` — Go-сервер, SQLite, Docker и встроенная веб-панель.
- `server/internal/api/web/` — HTML, CSS и JavaScript веб-панели.

## Развёртывание сервера через Docker

Требуются Docker и Docker Compose. `ffprobe` уже установлен в образе и используется для определения длительности аудио.

1. Перейдите в каталог сервера и создайте локальную конфигурацию:

   ```bash
   cd server
   cp .env.example .env
   ```

2. Отредактируйте `.env`:
   - укажите путь к музыке в `MUSIC_HOST_DIR`;
   - задайте `MUSIFY_USERNAME` и надёжный `MUSIFY_PASSWORD`;
   - создайте `JWT_SECRET` длиной не менее 32 байт, например:

     ```bash
     openssl rand -hex 32
     ```

3. Запустите сервер:

   ```bash
   docker compose up -d --build
   ```

4. Откройте веб-панель:

   ```text
   http://<адрес-сервера>:8080/
   ```

Проверка состояния и просмотр журналов:

```bash
docker compose ps
docker compose logs -f musify-server
```

Обновление до новой версии исходников:

```bash
docker compose up -d --build
```

Музыкальный каталог монтируется только для чтения. База данных и обложки сохраняются в каталоге `MUSIFY_DATA_HOST_DIR`. `MUSIFY_USERNAME` и `MUSIFY_PASSWORD` применяются при создании первоначального пользователя; задайте их до первого запуска.

### Параметры Docker Compose

| Переменная | По умолчанию | Назначение |
|---|---|---|
| `MUSIC_HOST_DIR` | обязательная | Каталог музыки на хосте |
| `MUSIFY_DATA_HOST_DIR` | `./data` | Каталог базы данных и обложек на хосте |
| `MUSIFY_BIND_ADDRESS` | `0.0.0.0` | Адрес интерфейса хоста |
| `MUSIFY_PORT` | `8080` | Внешний HTTP-порт |
| `MUSIFY_USERNAME` | `musify` | Имя первоначального пользователя |
| `MUSIFY_PASSWORD` | обязательная | Пароль первоначального пользователя |
| `JWT_SECRET` | обязательная | Секрет подписи JWT, минимум 32 байта |
| `COVER_FETCH_ENABLED` | `true` | Фоновый поиск обложек в интернете |
| `COVER_PROVIDERS` | `musicbrainz,itunes,web` | Порядок и состав провайдеров |
| `COVER_WEB_SEARCH_API_KEY` | пусто | Ключ Brave Image Search; без него общий веб-поиск пропускается |
| `COVER_WEB_SEARCH_ENDPOINT` | Brave API | Альтернативный совместимый endpoint поиска изображений |
| `COVER_USER_AGENT` | `Musify/1.0 (self-hosted)` | Идентификатор клиента MusicBrainz; рекомендуется добавить контакт |
| `COVER_REQUEST_TIMEOUT` | `10s` | Таймаут загрузки изображения |
| `COVER_MAX_BYTES` | `10485760` | Максимальный размер исходного изображения |
| `COVER_MIN_SCORE` | `80` | Минимальная оценка автоматического совпадения |
| `COVER_FALLBACK_ENABLED` | `true` | Генерировать обложку, чтобы `coverId` был у каждого трека |

Файл `.env` и keystore-файлы исключены из Git. Не передавайте их вместе с репозиторием.

## Локальный запуск сервера без Docker

Требуются Go 1.26 или новее, а также `ffprobe` из пакета FFmpeg.

```bash
cd server
export MUSIC_DIR=/srv/music
export DATA_DIR="$PWD/data"
export MUSIFY_USERNAME=musify
export MUSIFY_PASSWORD='replace-with-a-strong-password'
export JWT_SECRET='replace-with-a-random-string-at-least-32-bytes-long'
go run ./cmd/musify-server
```

Дополнительные параметры процесса:

| Переменная | По умолчанию | Назначение |
|---|---|---|
| `ADDR` | `:8080` | Адрес и порт HTTP-сервера |
| `MUSIC_DIR` | `./music` | Каталог музыки внутри процесса |
| `DATA_DIR` | `./data` | Каталог данных |
| `TLS_CERT_FILE` | пусто | Путь к TLS-сертификату |
| `TLS_KEY_FILE` | пусто | Путь к закрытому TLS-ключу |

`TLS_CERT_FILE` и `TLS_KEY_FILE` нужно задавать вместе. Для внешнего доступа рекомендуется HTTPS или защищённая частная сеть.

## Сборка Android-клиента

Требуются JDK 17 или новее для запуска Gradle и Android SDK с платформой 37. Настроенная toolchain JDK 25 загружается Gradle автоматически. Android Studio создаёт `local.properties` автоматически; этот файл содержит локальный путь к SDK и не хранится в Git.

Windows:

```bat
gradlew.bat testDebugUnitTest assembleRelease
```

Linux/macOS:

```bash
./gradlew testDebugUnitTest assembleRelease
```

APK будет создан в `app/build/outputs/apk/release/app-release.apk`.

При входе адрес сервера можно ввести вручную. HTTP разрешён только для localhost и частных IP-адресов; для внешнего адреса используйте HTTPS.

### Адрес сервера по умолчанию

Чтобы предзаполнить адрес в форме входа, задайте `MUSIFY_DEFAULT_SERVER_URL` как переменную окружения или свойство Gradle:

```bat
gradlew.bat assembleRelease -PMUSIFY_DEFAULT_SERVER_URL=https://music.example.com
```

Для локальной сети значение может быть, например, `http://192.168.1.100:8080`. Пустое значение по умолчанию оставляет поле пустым.

### Подпись release APK

Для локальной установки без дополнительной настройки release-сборка подписывается стандартным debug-ключом Android. Для публикуемой версии задайте собственную подпись через переменные окружения или одноимённые свойства Gradle:

- `MUSIFY_KEYSTORE_FILE` — путь к keystore;
- `MUSIFY_KEYSTORE_PASSWORD` — пароль keystore;
- `MUSIFY_KEY_ALIAS` — alias ключа;
- `MUSIFY_KEY_PASSWORD` — пароль ключа.

Все четыре значения должны быть заданы вместе. Не добавляйте пароли и keystore в репозиторий.

## Проверка

Серверные тесты:

```bash
cd server
go test ./...
```

Android unit-тесты и release-сборка:

```bash
./gradlew testDebugUnitTest assembleRelease
```

UI-тесты Android на запущенном эмуляторе или подключённом устройстве:

```bash
./gradlew connectedDebugAndroidTest
```
