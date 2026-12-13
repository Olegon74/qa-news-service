# QA News Service

Учебный fullstack pet-project для GitHub-портфолио QA Automation / SDET.

Проект представляет собой простой сервис новостей, на котором в следующих этапах удобно писать автотесты:

- API-тесты
- UI-тесты
- contract-тесты
- WireMock-тесты
- Kafka-тесты
- Testcontainers-тесты

В репозитории есть backend, frontend, API/UI автотесты и интеграционные тесты Kafka и WireMock.

## Allure Reports в GitHub Pages

Отчёты публикует workflow [Test suites and Allure Pages](.github/workflows/allure-pages.yml):

- [Главная страница отчётов](https://Olegon74.github.io/qa-news-service/)
- [API Report](https://Olegon74.github.io/qa-news-service/api/)
- [UI Report](https://Olegon74.github.io/qa-news-service/ui/)
- [Kafka Report](https://Olegon74.github.io/qa-news-service/kafka/)
- [WireMock Report](https://Olegon74.github.io/qa-news-service/wiremock/)

Workflow запускает четыре независимые jobs на `main` и для pull requests. После тестов `allure-report` собирает доступные результаты и публикует HTML с `main`. Для pull requests результаты доступны в artifacts. В Actions → **Test suites and Allure Pages** → **Run workflow** можно выбрать `all`, `api`, `ui`, `kafka` или `wiremock`. При выборе одной группы отчёты остальных групп сохраняются. Отчёты появятся по ссылкам после первого успешного запуска публикации.

Перед первым запуском в GitHub откройте **Settings → Pages → Build and deployment → Source** и выберите **GitHub Actions**. В **Settings → Actions → General → Workflow permissions** разрешите **Read and write permissions**, чтобы workflow мог сохранять историю в ветке `allure-pages-state`. Для job `github-pages` не задавайте правило, которое блокирует публикацию с `main`. Убедитесь, что GitHub Pages разрешён для репозитория.

Каждая test job загружает `allure-results` и Maven XML reports даже при падении тестов. API запросы/ответы (с маскировкой токенов и паролей), UI скриншоты, Kafka JSON-события и ответы WireMock хранятся как Allure attachments. История каждого отчёта хранится отдельно в служебной ветке `allure-pages-state` и добавляется при следующей генерации. Если тесты упали, их job остаётся красной, но доступные результаты всё равно публикуются. Если тесты не создали ни одного Allure result, прежний отчёт сохраняется.

Локальные команды для тех же Maven-профилей:

```bash
cd backend
mvn -B test -Pparallel-api -Dtag=API -Denv=dev
mvn -B test -Pparallel-ui -Dtag=UI -Denv=dev
mvn -B verify -Pkafka-it
mvn -B -Pwiremock-tests verify
```

API/UI команды требуют запущенные сервисы Docker Compose и параметры подключения, приведённые в workflow. Kafka integration tests поднимают Kafka и PostgreSQL через Testcontainers; для них нужен только Docker daemon.

## WireMock Integration Testing

При создании новости через `POST /api/news` можно указать необязательный `imageId`. News Service проверяет изображение через File Validation Service по `GET /api/files/{fileId}/validate`. Для валидного файла идентификатор сохраняется в PostgreSQL и возвращается в ответе. Если `imageId` отсутствует или равен `null`, проверка пропускается.

Базовый URL задаётся переменной `FILE_SERVICE_URL` (по умолчанию `http://localhost:8090`). Таймауты подключения и чтения по умолчанию составляют 2 секунды каждый.

```text
RestAssured
    |
    v
News API
    |
    +----> WireMock (File Validation Service)
    |
    v
PostgreSQL
```

WireMock воспроизводит ответы внешнего сервиса. RestAssured обращается к запущенному Spring Boot приложению, а PostgreSQL запускается через Testcontainers. WireMock JUnit 5 Extension автоматически управляет сервером на динамическом порту и сбрасывает stubs и журнал запросов между тестами. Spring получает адрес через `@DynamicPropertySource` до создания HTTP-клиента.

| Ответ File Validation Service | Результат News API |
| --- | --- |
| `200`, `valid=true` | `201 Created`, `imageId` сохранён |
| `200`, `valid=false` | `422 Unprocessable Entity` |
| `400 Bad Request` | `422 Unprocessable Entity` |
| `404 Not Found` | `422 Unprocessable Entity` |
| `500 Internal Server Error` | `502 Bad Gateway` |
| `503 Service Unavailable` | `503 Service Unavailable` |
| Задержка ответа больше read timeout | `504 Gateway Timeout` |
| `200` с некорректным JSON | `502 Bad Gateway` |

В каждом сценарии ошибки тест подтверждает отсутствие записи в PostgreSQL. Два дополнительных сценария проверяют ровно один `GET /api/files/img-123/validate` при наличии `imageId` и создание новости без обращений к WireMock при отсутствии поля.

Для запуска нужны Java 21, Maven и запущенный Docker Engine. Выполните команду из корня репозитория.

```bash
mvn -B -f backend/pom.xml -Pwiremock-tests verify
```

Allure results сохраняются в `backend/target/allure-results/`. Maven XML reports находятся в `backend/target/failsafe-reports/`. Чтобы открыть локальный HTML-отчёт, выполните `mvn -f backend/pom.xml allure:serve` или `allure serve backend/target/allure-results` с установленным Allure CLI. В отчёте видны запрос и ответ News API, настроенный ответ WireMock, фактический статус, проверка PostgreSQL и проверка запросов WireMock.

Job `wiremock-tests` запускается при push в `main` и в pull requests. Для отдельного запуска выберите **Actions → Test suites and Allure Pages → Run workflow → wiremock**. Скачайте Allure results и Maven reports из artifact `allure-results-wiremock` или откройте опубликованный отчёт после запуска с `main`. [WireMock Report](https://Olegon74.github.io/qa-news-service/wiremock/)

## Технологический стек

Backend:

- Java 21
- Spring Boot 3
- Maven
- Spring Web
- Spring Data JPA
- Hibernate
- PostgreSQL
- Jakarta Validation
- Lombok
- Spring Security
- JWT
- BCryptPasswordEncoder
- Springdoc OpenAPI / Swagger UI

Frontend:

- React
- Vite
- TypeScript
- Axios
- CSS без UI-библиотек

Инфраструктура:

- Docker Compose
- PostgreSQL 16
- Selenoid / Selenoid UI для remote UI-тестов
- GitHub Actions ручной запуск UI-тестов по выбранному браузеру, версии и разрешению

## Архитектура проекта

```text
qa-news-service/
+-- backend/
+-- frontend/
+-- docker-compose.yml
+-- README.md
+-- CODEX_MEMORY.md
`-- .gitignore
```

Корневой пакет backend:

```text
com.example.qanewsservice
```

Основные слои backend:

- `controller` - REST endpoints
- `service` - бизнес-логика
- `repository` - Spring Data JPA repositories
- `model` - JPA entities и enums
- `dto` - request/response DTO
- `mapper` - преобразование entity в DTO
- `exception` - обработка ошибок API
- `auth` - login, users, JWT
- `config` - security, CORS и OpenAPI

Основные модули frontend:

- `api` - запросы к backend через Axios
- `auth` - работа с `localStorage`
- `components` - UI-компоненты
- `types` - TypeScript-типы

## Backend endpoints

Base URL:

```text
http://localhost:8080
```

News API:

```text
POST   /api/news
GET    /api/news/{id}
GET    /api/news
PUT    /api/news/{id}
POST   /api/news/{id}/publish
POST   /api/news/{id}/archive
DELETE /api/news/{id}
```

Authentication API:

```text
POST /api/auth/login
```

Swagger UI:

```text
http://localhost:8080/swagger-ui/index.html
```

OpenAPI JSON:

```text
http://localhost:8080/v3/api-docs
```

## Аутентификация

Пользователи хранятся в PostgreSQL в таблице `users`.

Начальные тестовые пользователи создаются автоматически при старте приложения, если их ещё нет в базе данных.

Пароли хранятся только в виде BCrypt-хешей. Plain text passwords в базе данных не сохраняются.

Для авторизации API используется JWT token.

Тестовые пользователи:

```text
admin / admin123 / ADMIN
viewer / viewer123 / VIEWER
```

Authorization header:

```text
Authorization: Bearer <token>
```

SQL для просмотра пользователей без вывода password hash:

```sql
SELECT id, username, role, enabled, created_at, updated_at
FROM users;
```

## Роли и права доступа

`ADMIN` имеет полный доступ к новостям:

- создание
- просмотр списка
- просмотр одной новости
- редактирование
- публикация
- архивация
- удаление

`VIEWER` имеет доступ только на чтение:

- просмотр списка новостей
- просмотр одной новости

Разрешённые действия:

```text
ADMIN:
POST   /api/news
GET    /api/news
GET    /api/news/{id}
PUT    /api/news/{id}
POST   /api/news/{id}/publish
POST   /api/news/{id}/archive
DELETE /api/news/{id}

VIEWER:
GET    /api/news
GET    /api/news/{id}
```

Если JWT отсутствует или некорректен, API возвращает:

```text
401 Unauthorized
```

Если JWT валиден, но роли недостаточно, API возвращает:

```text
403 Forbidden
```

## Бизнес-правила новостей

Статусы новости:

```text
DRAFT
PUBLISHED
ARCHIVED
```

Правила:

- новая новость всегда создаётся в статусе `DRAFT`
- опубликовать можно только новость в статусе `DRAFT`
- после публикации статус становится `PUBLISHED`
- при публикации заполняется `publishedAt`
- архивировать можно только новость в статусе `PUBLISHED`
- после архивации статус становится `ARCHIVED`
- при архивации заполняется `archivedAt`
- редактировать можно новости в статусах `DRAFT` и `PUBLISHED`
- новость в статусе `ARCHIVED` редактировать нельзя
- удалить можно новости в статусах `DRAFT` и `ARCHIVED`
- новость в статусе `PUBLISHED` удалить нельзя
- некорректный переход статуса возвращает `409 Conflict`
- получение несуществующей новости возвращает `404 Not Found`
- невалидный request body возвращает `400 Bad Request`
- некорректный query parameter `status` возвращает `400 Bad Request`

## Формат ошибок

Ошибки backend возвращаются в едином формате:

```json
{
  "timestamp": "2026-06-26T12:00:00",
  "status": 400,
  "error": "Bad Request",
  "message": "Validation failed",
  "path": "/api/news",
  "validationErrors": {
    "title": "must not be blank"
  }
}
```

Поле `validationErrors` используется для ошибок валидации request body.

## Запуск через Docker Compose

Из корня проекта:

```bash
docker compose up --build
```

Будут подняты сервисы:

```text
PostgreSQL: localhost:5432
Backend:    http://localhost:8080
Frontend:   http://localhost:3000
```

Остановить сервисы:

```bash
docker compose down
```

Остановить сервисы и удалить PostgreSQL volume:

```bash
docker compose down -v
```

## Monitoring — Prometheus & Grafana

- [Разбор реализации по файлам и классам](docs/monitoring/implementation.md)
- [Руководство по запуску и использованию Prometheus и Grafana](docs/monitoring/usage.md)

Мониторинг показывает состояние backend во время API-запросов и автотестов. Prometheus собирает метрики каждые 10 секунд, Grafana автоматически загружает источник данных и дашборд.

```mermaid
flowchart LR
    Client["REST API / frontend / автотесты"] --> API["backend:8080"]
    API --> DB["PostgreSQL / HikariCP"]
    API --> Kafka["Kafka Producer"]
    API --> Actuator["backend:8082/actuator/prometheus"]
    Prometheus["Prometheus"] -->|scrape| Actuator
    Grafana["Grafana"] -->|PromQL| Prometheus
```

### Запуск в Docker Desktop

В корне репозитория создай `.env` по примеру [.env.example](.env.example). Если файл уже есть, добавь в него значения. Укажи собственный непустой `GRAFANA_ADMIN_PASSWORD`. Значение `SPRING_PROFILES_ACTIVE=monitoring` включает management-порт backend, а `FRONTEND_PORT=3001` освобождает порт 3000 для Grafana. Compose включает контейнеры мониторинга через свой профиль, а Spring отдельно читает профиль из `.env`.

```bash
docker compose config --profiles
docker compose --profile monitoring up -d --build
docker compose --profile monitoring up -d
docker compose --profile monitoring ps
docker compose --profile monitoring logs -f prometheus grafana
```

При первом запуске собери backend с новыми зависимостями через `--build`. Для следующих запусков достаточно команды без этого флага.

- [Grafana](http://127.0.0.1:3000) принимает логин `admin` и пароль из `.env` при создании базы Grafana. Существующий пароль хранится в её volume и меняется через настройки аккаунта.
- [QA News Service — Application Monitoring](http://127.0.0.1:3000/d/qa-news-application/qa-news-service-application-monitoring) находится в папке `QA News Service`. Источник `Prometheus` подключается автоматически.
- [Prometheus Targets](http://127.0.0.1:9090/targets) показывает `UP` для `qa-news-service` после запуска backend и первого scrape.
- Frontend доступен на [localhost:3001](http://localhost:3001), backend API на [localhost:8080](http://localhost:8080). Для UI-тестов с браузером на хосте передай `-Dui.base_url=http://localhost:3001`. Для браузера Selenoid внутри `qa-news-network` собери frontend с `VITE_API_BASE_URL=/` и передай `-Dui.base_url=http://frontend`. При стандартном запуске без этих настроек frontend использует порт 3000.

Actuator слушает отдельный порт 8082. Docker Compose оставляет его внутри сети `qa-news-network`. Через этот порт доступны `health` и `prometheus`. Бизнес-API использует прежние правила JWT. Для просмотра метрик из Docker:

```bash
docker compose --profile monitoring exec -T prometheus wget -qO- http://backend:8082/actuator/prometheus
```

Для запуска backend в IntelliJ IDEA останови контейнер `backend`, оставь `postgres`, `kafka`, `prometheus` и `grafana` запущенными и активируй Spring-профиль `monitoring` в Run Configuration. Замени target `backend:8082` на `host.docker.internal:8082` в [prometheus.yml](monitoring/prometheus/prometheus.yml) и перезапусти Prometheus через `docker compose --profile monitoring restart prometheus`. Actuator по умолчанию слушает `127.0.0.1`. Если Docker Desktop не достигает loopback хоста, укажи для `QA_NEWS_MANAGEMENT_ADDRESS` доступный из Docker адрес хоста и ограничь доступ к TCP 8082 в Windows Firewall локальным Docker-окружением. Для возврата к Compose восстанови target `backend:8082`.

### Панели дашборда

| Группа | Панель | Что показывает |
| --- | --- | --- |
| HTTP API | HTTP Requests / sec | Запросы к `/api/**` в секунду |
| HTTP API | HTTP Response Time p95 | p95 времени ответа в миллисекундах по histogram buckets |
| HTTP API | HTTP Error Rate | Доли 4xx и 5xx в процентах |
| JVM | JVM Heap Usage | Используемая и выделенная JVM heap-память в байтах |
| JVM | JVM GC | Паузы GC в секунду и их средняя длительность в миллисекундах |
| JVM | CPU Usage | Доля CPU, используемая JVM-процессом |
| JVM | JVM Threads | Живые потоки и потоки-демоны |
| Database | PostgreSQL HikariCP | Активные и свободные соединения, потоки в ожидании |
| Kafka | Kafka Producer | Отправленные записи, ошибки и повторные отправки по нативным счётчикам Kafka |
| Business Metrics | News Business Metrics | Подтверждённые публикации и неуспешные попытки по причинам |

HTTP-графикам нужны API-запросы и минимум два scrape в окне вычисления. При отсутствии запросов p95 и доли ошибок остаются пустыми. Средняя пауза GC появляется после сборки мусора. Kafka создаёт producer при первой отправке, поэтому его метрики появляются после первой публикации или архивации. Boot автоматически подключает нативные метрики producer, JVM, CPU, HTTP и HikariCP. [Spring Boot Actuator Metrics](https://docs.spring.io/spring-boot/3.3/reference/actuator/metrics.html)

### События публикации

- `news_published_total` увеличивается один раз после коммита перехода `DRAFT → PUBLISHED`. Параллельные изменения одной записи сериализуются блокировкой строки PostgreSQL. Повторный запрос получает 409.
- `news_publication_failures_total{reason="…"}` учитывает `invalid_status` для запрещённого перехода, `not_found` для отсутствующей новости и `technical_error` для ошибки доступа к БД при чтении или неподтверждённого завершения транзакции после начала перехода. Отклонения на уровне JWT и ошибки доставки Kafka после коммита учитываются отдельно HTTP- и Kafka-метриками.

Эти счётчики отражают события приложения. Один автотест может создать несколько таких событий или вообще их не вызвать. После перезапуска backend его счётчики начинают отсчёт заново, а Prometheus хранит предыдущие измерения.

### Демонстрация

Из корня репозитория в PowerShell:

```powershell
.\monitoring\scripts\generate-demo-traffic.ps1
```

Скрипт предложит ввести пароль администратора backend или прочитает его из `QA_NEWS_ADMIN_PASSWORD`. Он создаёт четыре временные новости, выполняет три успешные публикации, три повторных запроса с 409, одну попытку с 404 и 24 GET-запроса. Для очистки собственных записей скрипт архивирует опубликованные новости и удаляет их. Если очистка прервётся, запись можно найти по заголовку `Monitoring demo`. После выполнения подожди один-два scrape и открой дашборд.

![Grafana Dashboard с реальными метриками после запуска демонстрации](docs/images/grafana-dashboard.png)

Отдельные проверки JUnit используют PostgreSQL Testcontainers и Actuator. Их можно запустить через `mvn -f backend/pom.xml -Dtest=MonitoringMetricsTest test` с запущенным Docker. Grafana и Prometheus для них не требуются.

### Остановка и хранение истории

```bash
docker compose --profile monitoring stop prometheus grafana
```

Prometheus хранит измерения 7 дней в `prometheus_data`. Grafana хранит настройки и учётную запись в `grafana_data`. Остановка, перезапуск и пересоздание контейнеров сохраняют эти данные. Удаление volumes уничтожает накопленную историю. Команда `docker compose --profile monitoring down -v` удаляет также `postgres_data`.

## Локальный запуск backend

Сначала запустить PostgreSQL:

```bash
docker compose up postgres
```

Затем запустить backend:

```bash
cd backend
mvn spring-boot:run
```

Локальные настройки подключения к PostgreSQL:

```text
Database: qa_news_db
Username: qa_news_user
Password: qa_news_password
Host:     localhost
Port:     5432
```

Backend будет доступен по адресу:

```text
http://localhost:8080
```

## Локальный запуск frontend

При необходимости создать `.env` на основе примера:

```bash
cd frontend
cp .env.example .env
```

Установить зависимости и запустить Vite:

```bash
npm install
npm run dev
```

Frontend будет доступен по адресу:

```text
http://localhost:3000
```

## PostgreSQL

Параметры подключения:

```text
Host:     localhost
Port:     5432
Database: qa_news_db
Username: qa_news_user
Password: qa_news_password
```

Ожидаемые таблицы:

```text
users
news
```

Таблицы создаются и обновляются Hibernate автоматически:

```yaml
spring.jpa.hibernate.ddl-auto: update
```

Flyway и Liquibase пока не используются.

## Swagger и OpenAPI

Swagger UI:

```text
http://localhost:8080/swagger-ui/index.html
```

OpenAPI JSON:

```text
http://localhost:8080/v3/api-docs
```

В Swagger настроена Bearer Authentication схема:

```text
bearerAuth
type: http
scheme: bearer
bearerFormat: JWT
```

Endpoint `/api/auth/login` не требует token.

Endpoints `/api/news/**` требуют JWT token.

## Frontend

Frontend реализован как простое одностраничное приложение без роутинга.

Основные возможности:

- login под `ADMIN`
- login под `VIEWER`
- logout
- сохранение token, username и role в `localStorage`
- автоматическая отправка `Authorization: Bearer <token>` во все news API requests
- создание новости под `ADMIN`
- просмотр списка новостей под `ADMIN` и `VIEWER`
- фильтрация по статусу
- просмотр деталей новости
- редактирование `DRAFT` и `PUBLISHED` новостей под `ADMIN`
- публикация `DRAFT` новости под `ADMIN`
- архивация `PUBLISHED` новости под `ADMIN`
- удаление `DRAFT` или `ARCHIVED` новости под `ADMIN`
- отображение validation errors
- отображение `Forbidden` при `403`
- очистка auth data и возврат на login при `401`

Role-based UI:

- `ADMIN` видит create, edit, publish, archive, delete и view actions
- `VIEWER` видит только view action
- `VIEWER` не видит форму создания и редактирования
- edit button виден только для `DRAFT` и `PUBLISHED`
- archived news нельзя редактировать

## Стабильные data-testid для UI-тестов

Auth:

```text
login-form
username-input
password-input
login-button
logout-button
current-user
current-role
auth-error-message
viewer-readonly-message
```

News form:

```text
news-form
title-input
preview-text-input
full-text-input
author-input
create-news-button
update-news-button
cancel-edit-button
```

Filter/list/details:

```text
status-filter
news-list
selected-news-details
success-message
error-message
```

Dynamic news elements:

```text
news-card-{id}
news-title-{id}
news-status-{id}
view-news-button-{id}
edit-news-button-{id}
publish-news-button-{id}
archive-news-button-{id}
delete-news-button-{id}
```

Где `{id}` - id новости.

## Примеры API-запросов

Login as ADMIN:

```bash
curl -X POST http://localhost:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"admin123"}'
```

Login as VIEWER:

```bash
curl -X POST http://localhost:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"viewer","password":"viewer123"}'
```

Create news with token:

```bash
curl -X POST http://localhost:8080/api/news \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer <token>" \
  -d '{
    "title": "Test news",
    "previewText": "Short preview",
    "fullText": "Full text",
    "author": "Oleg"
  }'
```

Get news list with token:

```bash
curl -X GET http://localhost:8080/api/news \
  -H "Authorization: Bearer <token>"
```

Get news list by status:

```bash
curl -X GET "http://localhost:8080/api/news?status=DRAFT" \
  -H "Authorization: Bearer <token>"
```

Publish news:

```bash
curl -X POST http://localhost:8080/api/news/1/publish \
  -H "Authorization: Bearer <token>"
```

Archive news:

```bash
curl -X POST http://localhost:8080/api/news/1/archive \
  -H "Authorization: Bearer <token>"
```

Delete news:

```bash
curl -X DELETE http://localhost:8080/api/news/1 \
  -H "Authorization: Bearer <token>"
```

## Проверка сборки

Backend:

```bash
cd backend
mvn -DskipTests package
```

Frontend:

```bash
cd frontend
npm run build
```

Docker Compose config:

```bash
docker compose config
```

## UI-тесты через Selenoid

Локальный запуск поднимет приложение и Selenoid-совместимый hub, затем выполнит UI-тесты в Chrome по умолчанию:

```powershell
.\scripts\run-ui-selenoid.ps1
```

Если PowerShell открыт в папке `backend`, используйте `..\` в начале пути к скрипту:

```powershell
..\scripts\run-ui-selenoid.ps1 -Tag SMOKE
```

Для запуска полного набора уберите `-Tag SMOKE`.

Браузер и одну из двух предыдущих версий можно выбрать параметрами:

```powershell
.\scripts\run-ui-selenoid.ps1 -Browser firefox -BrowserVersion before_previous
.\scripts\run-ui-selenoid.ps1 -Browser opera -Tag SMOKE
```

Selenoid UI будет доступен на:

```text
http://localhost:8081
```

Ручной запуск в GitHub Actions находится в workflow `Manual UI tests in Selenoid`.
Доступны браузеры `chrome`, `firefox`, `opera`, `edge`; версии `previous`, `before_previous`; разрешения `1920x1080`, `1366x768`, `1280x720`. Safari требует macOS и `safaridriver`.
Подробности: [docs/selenoid-local-and-github-actions-guide.md](docs/selenoid-local-and-github-actions-guide.md).
