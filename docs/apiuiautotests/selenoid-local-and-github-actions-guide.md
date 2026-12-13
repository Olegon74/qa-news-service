# UI-тесты в Selenoid — локальный запуск и GitHub Actions

## Доступные браузеры

Образы закреплены в [`selenoid/browsers.json`](../../selenoid/browsers.json). Используется WebSummoner 1.1.1 — поддерживаемый форк Selenoid с тем же адресом WebDriver и совместимыми возможностями `selenoid:options`. Он нужен для актуальных образов и совместимости Opera с Selenium 4. Выбор `previous` и `before_previous` означает две версии перед последним тегом стабильного браузера, опубликованным на 15 октября 2026 года. При выпуске новых версий значения в каталоге нужно обновить.

| Браузер | `previous` (по умолчанию) | `before_previous` |
| --- | --- | --- |
| Google Chrome | 154.0 | 153.0 |
| Mozilla Firefox | 157.0 | 156.0 |
| Opera | 136.0 | 135.0 |
| Microsoft Edge | 154.0 | 153.0 |

Настоящий Safari поставляется только с macOS и `safaridriver`; образа с настоящим Safari для Linux-контейнера Selenoid нет. Доступные контейнеры на WebKitGTK не являются браузером Safari и не дадут достоверной проверки Safari.

## Локальный запуск в PowerShell и Docker Desktop

Запустите Docker Desktop в режиме Linux containers и откройте PowerShell в корне `qa-news-service`, где лежит [`docker-compose.yml`](../../docker-compose.yml).

### Поднять только Selenoid и его UI

Если приложение уже работает, скачайте образ браузера и запустите два сервиса из профиля `ui-tests`:

```powershell
docker pull websummoner/chrome:154.0
docker compose --profile ui-tests up -d selenoid selenoid-ui
docker compose --profile ui-tests ps
```

Для другого браузера подставьте тег из [каталога образов](../../selenoid/browsers.json). Selenoid запускает контейнер выбранного браузера при создании WebDriver-сессии.

| Что открыть | Адрес |
| --- | --- |
| Selenoid UI со списком браузерных сессий | [http://localhost:8081](http://localhost:8081) |
| Статус Selenoid в JSON | [http://localhost:4444/status](http://localhost:4444/status) |
| Endpoint WebDriver для тестов на компьютере | `http://localhost:4444/wd/hub` |
| Endpoint WebDriver для Maven-контейнера в сети `qa-news-network` | `http://selenoid:4444/wd/hub` |

Пустой список сессий в UI до запуска тестов ожидаем. Во время прогона откройте сессию, чтобы наблюдать работу браузера.

### Запустить приложение и UI-тесты одной командой

Для обычного локального запуска используйте [`run-ui-selenoid.ps1`](../../scripts/run-ui-selenoid.ps1). Скрипт проверяет frontend на порту `3000`.

```powershell
.\scripts\run-ui-selenoid.ps1
```

Если PowerShell открыт в папке `backend`, используйте `..\` в начале пути к скрипту:

```powershell
..\scripts\run-ui-selenoid.ps1 -Tag SMOKE
```

Для запуска полного набора уберите `-Tag SMOKE`.

Скрипт скачает нужный образ, соберёт и запустит PostgreSQL, backend, frontend и Selenoid-совместимый hub, дождётся их готовности и выполнит UI-тесты в Maven-контейнере. Локально установленные Java и Maven не нужны. По умолчанию запускается Chrome 154.0. Для загрузки сразу всех восьми образов используйте `-PullAllBrowsers`.

Команды для smoke-тестов и выбора браузера:

```powershell
.\scripts\run-ui-selenoid.ps1 -Tag SMOKE
.\scripts\run-ui-selenoid.ps1 -Browser firefox -BrowserVersion before_previous
.\scripts\run-ui-selenoid.ps1 -Browser edge -Tag SMOKE -BrowserSize 1366x768
```

### Запустить вместе с Prometheus и Grafana

Подготовьте корневой `.env` по [руководству по мониторингу](../monitoring/usage.md). Для совместного запуска нужны `SPRING_PROFILES_ACTIVE=monitoring`, `FRONTEND_PORT=3001` и пароль Grafana. Скрипт из предыдущего раздела проверяет порт `3000`, который в этом режиме занимает Grafana. Здесь используйте ручной запуск:

```powershell
docker pull websummoner/chrome:154.0
$env:VITE_API_BASE_URL = '/'
docker compose --profile monitoring --profile ui-tests up -d --build
docker compose --profile monitoring --profile ui-tests ps
```

В браузерном контейнере frontend доступен по `http://frontend`. При сборке с `VITE_API_BASE_URL=/` frontend обращается к API по относительному пути `/api`, а nginx пересылает запросы в `backend:8080`. С компьютера frontend открывается на [localhost:3001](http://localhost:3001), Selenoid UI — на [localhost:8081](http://localhost:8081), Grafana — на [127.0.0.1:3000](http://127.0.0.1:3000).

После запуска backend и Selenoid выполните smoke-тесты из корня проекта через Maven-контейнер. Команда использует тот же backend, с которого Prometheus собирает метрики:

```powershell
$backendPath = (Resolve-Path .\backend).Path
docker run --rm --network qa-news-network `
    -v "${backendPath}:/work" -v qa-news-maven-cache:/root/.m2 -w /work `
    maven:3.9.11-eclipse-temurin-21 `
    mvn -B test -Pparallel-ui '-Dtag=SMOKE' '-Denv=dev' `
    '-Dapi.base_url=http://backend:8080' '-Dui.base_url=http://frontend' `
    '-Ddb.jdbc_url=jdbc:postgresql://postgres:5432/qa_news_db' `
    '-Dremote_url=http://selenoid:4444/wd/hub' '-Dbrowser=chrome' `
    '-Dbrowser_version=154.0' '-Dbrowser_size=1920x1080' '-Dheadless=false'
```

Для полного UI-набора передайте `'-Dtag=UI'`. Во время прогона можно наблюдать браузер в Selenoid UI, а HTTP-метрики и события публикации — в [дашборде Grafana](http://127.0.0.1:3000/d/qa-news-application/qa-news-service-application-monitoring).

### Запуск кнопкой Run в IntelliJ IDEA через Selenoid

IntelliJ запускает JUnit на компьютере, а Selenoid запускает Chrome в Docker. Ниже пример для класса [`CreatingNewsUiTests`](../../backend/src/test/java/com/example/qanewsservice/autotests/ui/tests/CreatingNewsUiTests.java). Эти же VM options подходят для других UI-тестов проекта.

#### 1. Подготовить контейнеры

Запустите Docker Desktop. Для этого сценария нужны PostgreSQL, Kafka, backend, frontend, Selenoid и Selenoid UI. Если контейнеры уже работают, проверьте, что [Selenoid отвечает на `/status`](http://localhost:4444/status), а frontend был собран с `VITE_API_BASE_URL=/`.

Для первого запуска вместе с Grafana подготовьте [.env для мониторинга](../monitoring/usage.md#1-подготовить-окружение). Выполните в PowerShell **из корня проекта**:

```powershell
docker pull websummoner/chrome:154.0
$env:VITE_API_BASE_URL = '/'
$env:APP_CORS_ALLOWED_ORIGINS = 'http://localhost:3001,http://frontend'
docker compose --profile monitoring --profile ui-tests up -d --build
docker compose --profile monitoring --profile ui-tests ps
```

Для обычного запуска без Grafana с frontend на порту `3000` используйте профиль `ui-tests` и значение CORS `http://localhost:3000,http://frontend`. Если PowerShell открыт в папке `backend`, сначала выполните `Set-Location ..` или передайте `-f ..\docker-compose.yml` после `docker compose`.

#### 2. Задать VM options

1. В IntelliJ откройте модуль `backend` и файл `CreatingNewsUiTests.java` в `src/test/java`. Для запуска этого проекта используйте JDK 21.
2. Откройте **Run → Edit Configurations…**. В списке **JUnit** выберите конфигурацию **CreatingNewsUiTests**. Если её ещё нет, нажмите **+ → JUnit**, выберите **Test kind → Class** и укажите класс `com.example.qanewsservice.autotests.ui.tests.CreatingNewsUiTests` и модуль backend.
3. В этой конфигурации откройте **Modify options → Add VM options**, если поле **VM options** скрыто. Вставьте параметры одной строкой. Если уже задано `-Dui.base_url=http://localhost:3001`, замените его.

```text
-Dremote_url=http://localhost:4444/wd/hub -Dui.base_url=http://frontend -Dbrowser=chrome -Dbrowser_version=154.0 -Dheadless=false
```

4. Нажмите **Apply → OK**. Если запускаете отдельный метод своей конфигурацией JUnit, добавьте параметры и в неё. Изменения в **Edit configuration templates → JUnit** применяются при создании новых конфигураций. Существующую конфигурацию класса или метода редактируйте отдельно.

| Параметр | Откуда используется |
| --- | --- |
| `remote_url=http://localhost:4444/wd/hub` | IntelliJ и JUnit работают на компьютере и подключаются к опубликованному порту Selenoid. |
| `ui.base_url=http://frontend` | Chrome работает в сети Docker `qa-news-network` и открывает frontend по имени Compose-сервиса. |
| `browser=chrome`, `browser_version=154.0` | Selenoid выбирает образ Chrome по каталогу `browsers.json`. |
| `headless=false` | Chrome запускается в графическом режиме, сессию можно наблюдать в Selenoid UI. |

#### 3. Запустить класс и посмотреть сессию

Откройте [Selenoid UI](http://localhost:8081/#/) перед запуском. В IntelliJ выберите настроенную конфигурацию **CreatingNewsUiTests** в верхней панели и нажмите **Run**. Зелёная кнопка рядом с объявлением класса тоже запускает все тесты класса. Кнопка рядом с методом запускает только этот тест и может использовать его отдельную конфигурацию.

Сессия появляется, когда тест открывает страницу в Chrome. После завершения каждого теста Selenide закрывает браузер, поэтому короткую сессию удобно смотреть сразу после запуска. Для прогона кнопкой Run скрипт `run-ui-selenoid.ps1` и команда Maven не требуются.

#### Когда нужно обновить CORS

Если форма входа открывается и авторизация проходит, отдельно пересоздавать backend не нужно. Если форма показывает `403` и при проверке запроса backend отвечает `Invalid CORS request`, проверьте разрешённые origins. Для браузера в Selenoid используется `http://frontend`, для обычного браузера на компьютере при включённом мониторинге — `http://localhost:3001`. При совместной работе можно разрешить оба адреса.

Если Compose уже запущен с мониторингом, из папки **`backend`** выполните:

```powershell
$env:APP_CORS_ALLOWED_ORIGINS = 'http://localhost:3001,http://frontend'
docker compose -f ..\docker-compose.yml --profile monitoring up -d --no-deps backend
```

Из корня проекта та же команда запускается без `-f ..\docker-compose.yml`. Compose применяет новое окружение при пересоздании backend. После его запуска повторите прогон в IntelliJ. Для постоянной настройки в Compose добавьте `APP_CORS_ALLOWED_ORIGINS=http://localhost:3001,http://frontend` в корневой `.env`. Текущий `run-ui-selenoid.ps1` подставляет свой список с портом `3000`, поэтому при работающей Grafana используйте команды ручной подготовки выше.

Для сравнения, запуск в Chrome **на компьютере** с Grafana использует `-Dui.base_url=http://localhost:3001` и пустое значение `remote_url`. Сессия такого прогона отсутствует в Selenoid UI.

### Логи и остановка

```powershell
docker compose --profile ui-tests logs -f selenoid selenoid-ui
```

`Ctrl+C` завершает просмотр логов. Чтобы остановить только Selenoid и его UI, сохранив запущенное приложение и мониторинг:

```powershell
docker compose --profile ui-tests stop selenoid selenoid-ui
```

Чтобы остановить и удалить контейнеры после обычного UI-прогона без удаления именованных volumes:

```powershell
docker compose --profile ui-tests down
```

## GitHub Actions

Workflow [`.github/workflows/manual-ui-selenoid-tests.yml`](../../.github/workflows/manual-ui-selenoid-tests.yml) запускается вручную через **Actions → Manual UI tests in Selenoid → Run workflow**. Параметры: браузер, одна из двух версий, разрешение, тег тестов и лимит параллельных сессий. Без изменения параметров он запускает все UI-тесты в Chrome 154.0.

Workflow скачивает выбранный образ, поднимает стек, выполняет Maven-тесты, сохраняет Surefire, Allure и логи как artifacts и останавливает временные контейнеры.
