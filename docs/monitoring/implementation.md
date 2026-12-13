# Реализация мониторинга QA News Service

Этот разбор показывает, как метрика проходит от Java-кода до панели Grafana и за что отвечает каждый файл. Команды запуска, адреса и примеры запросов собраны в [руководстве по использованию](usage.md).

## Как связаны компоненты

```mermaid
flowchart LR
    Client["Frontend, API-клиенты, автотесты"] --> API["Spring Boot API · backend:8080"]
    API --> DB["PostgreSQL / HikariCP"]
    API --> Kafka["Kafka Producer"]
    API --> Micrometer["Micrometer · HTTP, JVM, БД, Kafka, бизнес-события"]
    Micrometer --> Actuator["Actuator · backend:8082/actuator/prometheus"]
    Prometheus["Prometheus · хранит временные ряды"] -->|"GET каждые 10 с"| Actuator
    Grafana["Grafana · показывает панели"] -->|"PromQL"| Prometheus
```

Spring Boot регистрирует стандартные метрики через Micrometer. Actuator отдаёт текущие значения в текстовом формате Prometheus. Prometheus опрашивает endpoint, добавляет метки цели `job` и `instance` и записывает временные ряды. Grafana выполняет запросы к Prometheus через свой сервер и отображает результат. Браузеру достаточно доступа к Grafana.

## Пакет конфигурации запуска

| Файл | Что делает |
| --- | --- |
| [`.env.example`](../../.env.example) | Шаблон для локального `.env`. Включает Spring-профиль `monitoring`, предлагает порт `3001` для frontend и оставляет `GRAFANA_ADMIN_PASSWORD` пустым для заполнения. Docker Compose подставляет значения из локального `.env`. |
| [`docker-compose.yml`](../../docker-compose.yml) | Добавляет `prometheus` и `grafana` в профиль Compose `monitoring`. Использует закреплённые версии образов, политику перезапуска `unless-stopped` и сеть `qa-news-network`. Публикует только loopback-адреса для этих двух UI. |
| [`monitoring/prometheus/prometheus.yml`](../../monitoring/prometheus/prometheus.yml) | Объявляет job `qa-news-service`, цель `backend:8082` и путь `/actuator/prometheus`. Интервал опроса составляет 10 секунд, таймаут — 5 секунд. |

Compose монтирует конфигурации в контейнеры в режиме чтения. Prometheus записывает данные в `prometheus_data` и хранит их 7 дней. Grafana хранит SQLite-базу с учётной записью и настройками в `grafana_data`. При старте Grafana проверяет, что пароль передан, отключает анонимный вход и регистрацию пользователей.

Профили включаются на двух уровнях. Команда с `--profile monitoring` выбирает контейнеры Prometheus и Grafana. Значение `SPRING_PROFILES_ACTIVE=monitoring` включает management-сервер внутри backend. Compose передаёт `QA_NEWS_MANAGEMENT_ADDRESS=0.0.0.0`, чтобы его мог опрашивать соседний контейнер. Spring читает эту переменную только из конфигурации профиля. Порт `8082` у backend доступен в Docker-сети, в опубликованных портах backend есть только `8080`.

Переменная `FRONTEND_PORT` управляет портом frontend на хосте. Без значения применяется `3000`. Для совместного запуска с Grafana frontend переносится на `3001`, а значение CORS для `http://localhost` по умолчанию использует тот же порт.

## Пакет Spring Boot, Actuator и безопасности

| Файл или класс | Что делает |
| --- | --- |
| [`backend/pom.xml`](../../backend/pom.xml) | Подключает `spring-boot-starter-actuator` и `micrometer-registry-prometheus`. Версии библиотек управляются Spring Boot BOM проекта. |
| [`application.yml`](../../backend/src/main/resources/application.yml) | Отключает Actuator endpoints по умолчанию и задаёт выключенный экспорт Prometheus для обычного запуска. |
| [`application-monitoring.yml`](../../backend/src/main/resources/application-monitoring.yml) | Открывает отдельный management-сервер на `8082` для `health` и `prometheus`. Включает экспорт Prometheus и histogram buckets для `http.server.requests`, из которых вычисляется p95. При запуске вне Compose адрес по умолчанию — `127.0.0.1`. |
| [`config.MonitoringSecurityConfig`](../../backend/src/main/java/com/example/qanewsservice/config/MonitoringSecurityConfig.java) | В профиле `monitoring` создаёт приоритетную цепочку Spring Security для Actuator. `managementSecurity()` разрешает запросы к двум включённым endpoint без JWT и отклоняет остальные совпавшие management-запросы. |
| [`config.SecurityConfig`](../../backend/src/main/java/com/example/qanewsservice/config/SecurityConfig.java) | Основная цепочка явным образом запрещает `/actuator` и `/actuator/**` вне разрешающей цепочки мониторинга. Для бизнес-API продолжают применяться JWT и роли `ADMIN` и `VIEWER`. |

Actuator и Micrometer подхватывают стандартные измерения HTTP-сервера, JVM, CPU и HikariCP через автоконфигурацию. Spring Boot также подключает слушатель Micrometer к фабрике Kafka Producer. После первой фактической отправки в Actuator появляются нативные метрики producer. [Spring Boot Actuator Metrics](https://docs.spring.io/spring-boot/3.3/reference/actuator/metrics.html)

## Пакет доменных метрик

| Файл или класс | Что делает |
| --- | --- |
| [`monitoring.NewsPublicationMetrics`](../../backend/src/main/java/com/example/qanewsservice/monitoring/NewsPublicationMetrics.java) | Регистрирует Micrometer Counters в `MeterRegistry`. Слушает `NewsEvent` после коммита, увеличивает счётчик публикаций для `NEWS_PUBLISHED` и предоставляет методы для регистрации ошибок. |
| [`service.impl.NewsServiceImpl`](../../backend/src/main/java/com/example/qanewsservice/service/impl/NewsServiceImpl.java) | В `publishNews()` определяет причину бизнес-ошибки, регистрирует наблюдение за завершением транзакции и публикует событие успешного перехода. `updateNews()`, `archiveNews()` и `deleteNews()` используют тот же способ блокировки строки при изменении записи. |
| [`repository.NewsRepository`](../../backend/src/main/java/com/example/qanewsservice/repository/NewsRepository.java) | Метод `findByIdForUpdate()` получает запись с `PESSIMISTIC_WRITE`. Параллельные операции изменения одной новости по очереди проверяют её состояние в PostgreSQL. |

### Что происходит при публикации

1. Запрос `POST /api/news/{id}/publish` проходит JWT-проверку и попадает в транзакционный `publishNews()`.
2. Сервис блокирует строку новости и проверяет, что её статус — `DRAFT`. При двух запросах к одному черновику второй ждёт, затем видит `PUBLISHED` и получает HTTP 409.
3. Сервис регистрирует `countIfPublicationDoesNotCommit()`, сохраняет статус `PUBLISHED` и передаёт в Spring событие `NEWS_PUBLISHED`.
4. После коммита `onCommittedNewsEvent()` увеличивает `news.published`. В Prometheus счётчик экспортируется как `news_published_total`. Существующий [`NewsEventAfterCommitListener`](../../backend/src/main/java/com/example/qanewsservice/kafka/producer/NewsEventAfterCommitListener.java) обрабатывает Kafka-отправку отдельно.

### Что считается ошибкой

| Метка `reason` | Когда растёт `news_publication_failures_total` |
| --- | --- |
| `invalid_status` | Запись существует, но переход из текущего состояния запрещён. В том числе повторная публикация даёт HTTP 409. |
| `not_found` | Новость отсутствует. API возвращает HTTP 404. |
| `technical_error` | Поиск с блокировкой завершился ошибкой доступа к БД или начатый переход завершился без подтверждённого коммита. |

При откате слушатель успешной публикации пропускает событие, а транзакционный callback увеличивает `technical_error`. Ошибки JWT и валидации запроса видны в HTTP-метриках. Ошибка доставки в Kafka после коммита относится к Kafka-метрикам. У счётчиков нет меток с ID, заголовком или токеном. Счётчики относятся к операциям приложения и сбрасываются при перезапуске backend. Предыдущие значения сохраняются в Prometheus в пределах retention.

## Пакет provisioning и дашборда Grafana

| Файл | Что делает |
| --- | --- |
| [`grafana/provisioning/datasources/prometheus.yml`](../../monitoring/grafana/provisioning/datasources/prometheus.yml) | При запуске создаёт источник `Prometheus` с UID `qa-news-prometheus` и адресом `http://prometheus:9090`. Запросы идут через сервер Grafana. Интервал источника — 10 секунд. |
| [`grafana/provisioning/dashboards/dashboards.yml`](../../monitoring/grafana/provisioning/dashboards/dashboards.yml) | Создаёт папку `QA News Service` с UID `qa-news-service` и загружает JSON из `/etc/grafana/dashboards`. Grafana перечитывает каталог каждые 30 секунд. |
| [`grafana/dashboards/qa-news-service.json`](../../monitoring/grafana/dashboards/qa-news-service.json) | Описывает 10 панелей, запросы PromQL, единицы, легенды и раскладку. UID дашборда — `qa-news-application`. Панели ссылаются на UID источника. Начальное окно — 15 минут, обновление — 10 секунд. |

| Панель | Что вычисляет |
| --- | --- |
| HTTP Requests / sec | Суммирует `rate(http_server_requests_seconds_count[...])` для URI из `/api/`. |
| HTTP Response Time p95 | Объединяет histogram buckets по `le`, вычисляет 95-й перцентиль и переводит секунды в миллисекунды. |
| HTTP Error Rate | Делит скорость ответов 4xx или 5xx на скорость всех API-ответов. Каждый класс имеет отдельный ряд в процентах. |
| JVM Heap Usage | Суммирует `jvm_memory_used_bytes` и `jvm_memory_committed_bytes` по областям heap. |
| JVM GC | Показывает частоту пауз из счётчика `jvm_gc_pause_seconds_count` и среднюю длительность из отношения скорости суммы пауз к скорости их числа. |
| CPU Usage | Показывает долю CPU процесса JVM из `process_cpu_usage`. Grafana отображает долю в процентах. |
| JVM Threads | Показывает живые и daemon-потоки JVM. |
| PostgreSQL HikariCP | Показывает активные и свободные соединения и потоки, ожидающие соединения, по имени пула. |
| Kafka Producer | Показывает накопительные `kafka_producer_record_send_total`, `kafka_producer_record_error_total` и `kafka_producer_record_retry_total` по экземпляру backend. |
| News Business Metrics | Показывает `news_published_total` и `news_publication_failures_total` с разбивкой по причинам. |

Изменения дашборда вносятся в JSON в репозитории. Поле `allowUiUpdates: false` у провайдера и поле `editable: false` у дашборда закрепляют файловый provisioning. [Документация Grafana provisioning](https://grafana.com/docs/grafana/latest/administration/provisioning/)

## Пакет проверок и демонстрации

| Файл | Что делает |
| --- | --- |
| [`MonitoringMetricsTest.java`](../../backend/src/test/java/com/example/qanewsservice/integration/monitoring/MonitoringMetricsTest.java) | Стартует Spring Boot с профилем `monitoring`, отдельными портами API и Actuator и изолированной базой PostgreSQL Testcontainers. Использует RestAssured и подменяет отправку Kafka. |
| [`generate-demo-traffic.ps1`](../../monitoring/scripts/generate-demo-traffic.ps1) | Получает JWT через существующий login API, создаёт четыре черновика, выполняет три успешные публикации, три повторных запроса с 409, одну попытку с 404 и 24 GET-запроса. Хранит ID созданных записей и очищает их в `finally`. |
| [`grafana-dashboard.png`](../images/grafana-dashboard.png) | Скриншот рабочего дашборда после демонстрационных запросов. |
| [`README.md`](../../README.md#monitoring--prometheus--grafana) | Точка входа в документацию проекта с основными командами, схемой и ссылками на подробные материалы. |

В JUnit три сценария. `exposesHealthAndPrometheusOnTheManagementPort()` проверяет доступность нужных endpoint, запрет `/actuator/env` и сохранение JWT-проверки. `countsOneCommittedPublicationAndOneConflictForConcurrentAttempts()` отправляет два параллельных запроса и сравнивает прирост счётчиков. `countsNotFoundAndRollbackWithoutCountingPublication()` проверяет 404, откат и отсутствие прироста успешных публикаций после отката. Измерения берутся до и после операции в изолированном приложении. Grafana и Prometheus в этом запуске JUnit не участвуют.
