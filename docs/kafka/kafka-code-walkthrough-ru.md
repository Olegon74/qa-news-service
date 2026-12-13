# Kafka в qa-news-service: разбор реализации и автотестов

Этот документ объясняет, какие файлы были добавлены или изменены для Kafka, как проходит публикация события и что именно проверяют интеграционные тесты. Он рассчитан на чтение вместе с исходным кодом. Путь ко всем файлам ниже указан от корня репозитория `qa-news-service/`.

## 1. Общая картина

```mermaid
sequenceDiagram
    participant Client as HTTP-клиент
    participant API as NewsController
    participant Service as NewsServiceImpl
    participant DB as PostgreSQL
    participant Listener as NewsEventAfterCommitListener
    participant Producer as NewsEventProducer
    participant Broker as Kafka

    Client->>API: POST /api/news/{id}/publish + JWT
    API->>Service: publishNews(id)
    Service->>DB: изменить статус и дату
    Service->>Service: publishEvent(NewsEvent)
    Note over Service,Listener: Событие зарегистрировано внутри транзакции
    Service->>DB: commit транзакции
    DB-->>Listener: commit успешен
    Listener->>Producer: publishNewsPublishedEvent(event)
    Producer->>Broker: send(news.published, newsId, JSON)
    API-->>Client: HTTP 200
```

Для архивации последовательность такая же, но используется переход `PUBLISHED → ARCHIVED`, событие `NEWS_ARCHIVED` и топик `news.archived`.

**Важное различие:** `newsRepository.save(news)` подготавливает изменение в рамках текущей транзакции, но сам по себе не означает, что PostgreSQL уже выполнил commit. Поэтому Kafka вызывается не прямо из метода сервиса, а через обработчик `AFTER_COMMIT`.

## 2. Карта файлов

### Добавленные файлы backend

| Файл | Назначение |
| --- | --- |
| [`NewsEvent.java`](../../backend/src/main/java/com/example/qanewsservice/kafka/dto/NewsEvent.java) | Контракт JSON-события. |
| [`NewsTopicsConfig.java`](../../backend/src/main/java/com/example/qanewsservice/kafka/config/NewsTopicsConfig.java) | Описание двух топиков для автоматического создания Spring Kafka. |
| [`NewsEventProducer.java`](../../backend/src/main/java/com/example/qanewsservice/kafka/producer/NewsEventProducer.java) | Отправка записи в Kafka и обработка ошибок отправки. |
| [`NewsEventAfterCommitListener.java`](../../backend/src/main/java/com/example/qanewsservice/kafka/producer/NewsEventAfterCommitListener.java) | Запуск отправки только после успешного commit БД. |

### Изменённые файлы приложения и инфраструктуры

| Файл | Что изменено |
| --- | --- |
| [`NewsServiceImpl.java`](../../backend/src/main/java/com/example/qanewsservice/service/impl/NewsServiceImpl.java) | В методах `publishNews` и `archiveNews` формируется внутреннее `NewsEvent`. |
| [`application.yml`](../../backend/src/main/resources/application.yml) | Адрес Kafka, сериализаторы, параметры producer и имена топиков. |
| [`pom.xml`](../../backend/pom.xml) | Spring Kafka, тестовые зависимости, Testcontainers BOM и профиль `kafka-it`. |
| [`docker-compose.yml`](../../docker-compose.yml) | Kafka в режиме KRaft, внутренний и внешний listener, healthcheck и подключение backend. |
| [`.github/workflows/kafka-integration-tests.yml`](../../.github/workflows/kafka-integration-tests.yml) | Отдельная job для Kafka-тестов в GitHub Actions. |

### Добавленные файлы тестов

| Файл | Назначение |
| --- | --- |
| [`AbstractKafkaIntegrationTest.java`](../../backend/src/test/java/com/example/qanewsservice/integration/kafka/base/AbstractKafkaIntegrationTest.java) | Контейнеры, запуск приложения, подмена адресов, общие HTTP/БД методы. |
| [`KafkaTestConsumer.java`](../../backend/src/test/java/com/example/qanewsservice/integration/kafka/support/KafkaTestConsumer.java) | Независимое чтение реальных Kafka-записей и ожидание событий. |
| [`NewsPublishedKafkaIT.java`](../../backend/src/test/java/com/example/qanewsservice/integration/kafka/NewsPublishedKafkaIT.java) | Четыре проверки публикации. |
| [`NewsArchivedKafkaIT.java`](../../backend/src/test/java/com/example/qanewsservice/integration/kafka/NewsArchivedKafkaIT.java) | Три проверки архивации. |
| [`KafkaNegativeScenariosIT.java`](../../backend/src/test/java/com/example/qanewsservice/integration/kafka/KafkaNegativeScenariosIT.java) | Семь проверок отказов и отсутствия новых событий. |
| [`application-kafka-it.yml`](../../backend/src/test/resources/application-kafka-it.yml) | Настройки окружения интеграционных тестов и их таймауты. |

Также добавлен краткий [Kafka integration guide](../kafka-integration-guide.md). Этот документ подробнее разбирает код и проверки.

## 3. Как работает backend

### 3.1. `NewsEvent`: контракт сообщения

`NewsEvent` — Java `record` с полями:

| Поле | Смысл |
| --- | --- |
| `eventId` | Новый UUID для каждого события. Это ID события, а не новости. |
| `eventType` | `NEWS_PUBLISHED` либо `NEWS_ARCHIVED`. |
| `newsId` | ID новости из PostgreSQL. |
| `title` | Название новости на момент перехода статуса. |
| `status` | Новый статус: `PUBLISHED` либо `ARCHIVED`. |
| `occurredAt` | Момент формирования события. |
| `publishedAt` | Время публикации из сущности новости, только для публикации. |
| `archivedAt` | Время архивации из сущности новости, только для архивации. |

`@JsonInclude(NON_NULL)` исключает неиспользуемое поле времени: у `NEWS_PUBLISHED` нет `archivedAt`, у `NEWS_ARCHIVED` нет `publishedAt`. `@JsonFormat(shape = STRING)` заставляет Kafka JSON serializer записывать `Instant` строкой ISO-8601, например `2026-11-14T12:00:00Z`. Время в событии всегда выражено в UTC.

Kafka record состоит не только из JSON. У него есть отдельный **key**, равный `newsId.toString()`. Поэтому для новости с `id=123` запись имеет key `"123"` и JSON-событие в value.

### 3.2. `NewsServiceImpl`: где возникает событие

При `publishNews(id)` сервис:

1. Загружает новость. Если её нет — существующая логика возвращает `404`.
2. Разрешает действие только для `DRAFT`. Иначе возвращается `409`.
3. Устанавливает `PUBLISHED` и `publishedAt`.
4. Сохраняет новость через JPA.
5. Создаёт `NewsEvent` с новым UUID и публикует его через Spring `ApplicationEventPublisher`.
6. Возвращает существующий `NewsResponse`.

`archiveNews(id)` аналогично разрешён только для `PUBLISHED`, устанавливает `ARCHIVED` и `archivedAt`.

Здесь `ApplicationEventPublisher` публикует **внутреннее событие Spring**, а не запись Kafka. Оно будет обработано `NewsEventAfterCommitListener`. Если бизнес-метод завершится исключением и транзакция откатится, обработчик `AFTER_COMMIT` не вызовется.

В сущности `News` поля дат имеют тип `LocalDateTime`, который сам по себе не хранит часовой пояс. Новые даты переходов создаются по UTC и обрезаются до микросекунд (`ChronoUnit.MICROS`), что соответствует точности PostgreSQL. Для Kafka они превращаются в `Instant` через `ZoneOffset.UTC`. Формат существующего REST-ответа при этом не меняется.

### 3.3. `NewsEventAfterCommitListener`: граница транзакции

Метод `onNewsEvent` помечен `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)`. Spring вызывает его после успешного завершения транзакции PostgreSQL. Обработчик направляет `NEWS_PUBLISHED` в `publishNewsPublishedEvent`, а `NEWS_ARCHIVED` — в `publishNewsArchivedEvent`.

Это даёт гарантию порядка **«сначала commit БД, затем попытка отправки»**. Это не атомарная транзакция между PostgreSQL и Kafka. Если приложение упадёт после commit, но до отправки, событие может потеряться. Если Kafka недоступна, БД уже останется изменённой. Для гарантированной доставки потребовался бы Transactional Outbox; он здесь не реализован.

### 3.4. `NewsEventProducer`: отправка и ошибки

Producer использует `KafkaTemplate<String, NewsEvent>`. Spring Boot создаёт template и producer factory автоматически на основании `spring.kafka` в `application.yml`; отдельный `KafkaProducerConfig` здесь не нужен.

Метод `send` передаёт `topic`, key `newsId.toString()` и объект события. `KafkaTemplate.send()` возвращает future: callback `whenComplete` пишет в лог ошибку асинхронной доставки. `try/catch` отдельно ловит ошибку, возникшую непосредственно при запуске отправки. В обоих случаях лог содержит `newsId`, `eventId`, `eventType` и исключение. JWT и пароли туда не выводятся.

REST-запрос не ждёт подтверждения Kafka без ограничения. Параметр `max.block.ms=5000` ограничивает ожидание метаданных/буфера при вызове `send`; `request.timeout.ms=5000` и `delivery.timeout.ms=15000` ограничивают работу Kafka producer. Настроены `acks=all` и `retries=3`. Ошибка отправки после commit не отменяет уже сохранённое изменение БД.

### 3.5. `NewsTopicsConfig` и `application.yml`

`NewsTopicsConfig` регистрирует два Spring bean типа `NewTopic`. Spring Kafka `KafkaAdmin` при старте приложения использует их, чтобы создать `news.published` и `news.archived`, если топиков ещё нет. У каждого топика одна partition и одна replica — настройка для локального брокера.

Имена находятся в `app.kafka.topics.published` и `app.kafka.topics.archived`; Java-код читает свойства через `@Value`. Адрес брокера задаётся `spring.kafka.bootstrap-servers`. По умолчанию для запуска backend на компьютере это `localhost:9094`, а в Compose значение переопределяется на `kafka:9092`.

Сериализаторы в `application.yml`:

- key: `StringSerializer`, потому что key — строка;
- value: `JsonSerializer`, потому что value — объект `NewsEvent` в JSON.

## 4. Как устроен Kafka в Docker Compose

В [`docker-compose.yml`](../../docker-compose.yml) добавлен образ `apache/kafka:3.8.0`. Он работает в режиме **KRaft**: один процесс выполняет роли `broker,controller`; отдельный ZooKeeper не нужен.

Kafka отдаёт клиенту адрес брокера в metadata response. Поэтому важно, какой адрес указан в `KAFKA_ADVERTISED_LISTENERS`:

| Откуда подключается клиент | Bootstrap address | Рекламируемый адрес |
| --- | --- | --- |
| Backend внутри Compose network | `kafka:9092` | `kafka:9092` |
| Backend из IntelliJ на хосте | `localhost:9094` | `localhost:9094` |

Внутренний listener назван `INTERNAL`, внешний — `EXTERNAL`, отдельный `CONTROLLER` слушает `9093`. Настройка `KAFKA_LISTENER_SECURITY_PROTOCOL_MAP` связывает их с PLAINTEXT для локальной среды. Порт `9094` опубликован на хосте; порт `9092` используется внутри сети Compose.

Healthcheck вызывает Kafka CLI и проверяет, что broker отвечает. Backend имеет `depends_on: kafka: condition: service_healthy` и получает `SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:9092`. PostgreSQL и frontend остаются в существующей схеме.

## 5. Как запускается тестовое окружение

Тесты **не подключаются к Kafka из Docker Compose**. Их единственная внешняя инфраструктурная зависимость — работающий Docker daemon, доступный Testcontainers.

`AbstractKafkaIntegrationTest` — базовый класс всех трёх `*IT` классов:

1. Создаёт `PostgreSQLContainer` с `postgres:16` и `KafkaContainer` из пакета `org.testcontainers.kafka` с `apache/kafka:3.8.0`.
2. `Startables.deepStart(POSTGRES, KAFKA).join()` запускает оба контейнера перед инициализацией Spring context. Docker сам назначает свободные порты.
3. `@DynamicPropertySource` передаёт Spring Boot реальные JDBC URL, логин/пароль БД и bootstrap address Kafka из контейнеров.
4. `@SpringBootTest(webEnvironment = RANDOM_PORT)` поднимает настоящее приложение в тестовой JVM на свободном HTTP-порту. `@LocalServerPort` передаёт этот порт RestAssured.
5. Профиль `kafka-it` включает параметры из `application-kafka-it.yml`.
6. После завершения JVM shutdown hook останавливает контейнеры; Testcontainers Ryuk дополнительно очищает ресурсы при завершении процесса.

Статические контейнеры используются всеми тестовыми классами внутри одного запуска JVM. Тесты работают с собственными новостями; заголовок каждой новой новости содержит UUID. Контейнер PostgreSQL временный, поэтому состояние локальной базы в тесты не попадает.

Базовый класс через настоящий `POST /api/auth/login` получает JWT администратора перед каждым тестом. Для проверки VIEWER вызывается тот же endpoint с учётной записью viewer. Пользователи создаются существующим `DataInitializer` внутри временной БД. JWT заранее не записан в тесты. Новость создаётся через настоящий `POST /api/news`, переходы выполняются через настоящие HTTP endpoint. `JdbcTemplate` используется только для независимой проверки итогового состояния PostgreSQL.

### Настройки ожидания

В `application-kafka-it.yml` находятся:

| Свойство | Значение | Для чего |
| --- | --- | --- |
| `assignment-timeout` | `10s` | Максимум на получение consumer partition. |
| `positive-timeout` | `15s` | Максимум ожидания нужного события. |
| `negative-observation-window` | `3s` | Полный период проверки отсутствия нового события. |
| `poll-interval` | `200ms` | Интервал чтения Kafka. |

`spring.kafka.admin.fail-fast=true` заставляет тестовое приложение сообщить об ошибке старта при недоступном Kafka broker. Уменьшена подробность логов Kafka-клиента.

## 6. Почему тестовый consumer устроен именно так

`KafkaTestConsumer` создаёт настоящий `KafkaConsumer<String, String>`. JSON value сначала читается как строка и затем разбирается Jackson в `JsonNode`. Это позволяет тесту независимо проверить фактический JSON, не полагаясь на Java-десериализацию production DTO.

Для каждого теста создаётся уникальный `group.id` вида `kafka-it-<UUID>`. Порядок действий в конструкторе consumer:

1. `subscribe(topic)` регистрирует подписку.
2. Awaitility ограниченно вызывает `poll()` до появления assignment partition.
3. `seekToEnd()` ставит позицию на конец топика; `position()` принудительно завершает вычисление этой позиции **до HTTP-действия**.
4. Только после возврата из конструктора тест выполняет publish/archive запрос.

Таким образом, тест не пропускает новое событие из-за гонки при подписке и не принимает старое сообщение за результат текущего запроса. При чтении проверяется `newsId`; записи других тестов игнорируются. `try (KafkaTestConsumer consumer = ...)` закрывает consumer после каждого теста.

**Позитивное ожидание:** `awaitEvent(newsId, positiveTimeout)` использует Awaitility и повторяет ограниченный `poll()` до получения события с нужным `newsId` или до таймаута.

**Негативное ожидание:** `assertNoEvent(newsId, negativeWindow)` читает Kafka всё окно наблюдения. Один пустой `poll()` не считается доказательством; если в любой момент появляется событие для нужной новости, тест падает и выводит `eventId`. В Allure добавляется шаг с ID новости и длительностью окна. Вывод теста означает только, что события не было **в течение этих трёх секунд**; он не доказывает невозможность очень поздней отправки. `Thread.sleep()` не используется.

## 7. Что проверяют все 14 тестов

### `NewsPublishedKafkaIT`: 4 теста

| Метод | Действие и проверки |
| --- | --- |
| `successfulPublicationEmitsEvent` | Создаёт `DRAFT`, заранее готовит consumer, публикует через HTTP. Проверяет `200`, статус REST `PUBLISHED`, а в Kafka — `NEWS_PUBLISHED`, тот же `newsId` и `PUBLISHED`. |
| `eventPayloadHasCurrentTitleUuidAndUtcTimestamps` | Проверяет UUID `eventId`, актуальный title, статус, наличие `occurredAt`/`publishedAt`, ISO-8601 UTC с `Z`, отсутствие `archivedAt`. |
| `kafkaRecordKeyIsNewsId` | Проверяет, что key Kafka-записи равен строковому ID новости. |
| `databaseAndKafkaAgreeOnPublication` | Читает PostgreSQL: `status=PUBLISHED`, `published_at` заполнено. Сравнивает дату БД с `publishedAt` Kafka и проверяет тип/ID события. |

### `NewsArchivedKafkaIT`: 3 теста

Перед архивацией каждый тест создаёт `DRAFT` и успешно публикует её. Consumer для `news.archived` готовится перед запросом архивации.

| Метод | Действие и проверки |
| --- | --- |
| `successfulArchivalEmitsEvent` | Проверяет HTTP `200`, статус REST `ARCHIVED`, Kafka key, `NEWS_ARCHIVED`, ID, статус и актуальный title. |
| `archivePayloadHasUuidAndUtcTimestamps` | Проверяет UUID `eventId`, тип/ID/статус, `occurredAt` и `archivedAt` в UTC ISO-8601, отсутствие `publishedAt`. |
| `databaseAndKafkaAgreeOnArchival` | Читает PostgreSQL: `status=ARCHIVED`, `archived_at` заполнено. Сравнивает дату БД с `archivedAt` Kafka и проверяет ID/статус. |

### `KafkaNegativeScenariosIT`: 7 тестов

В каждом сценарии consumer нужного топика готов **до запроса**. Для существующей новости тест дополнительно читает статус через API и убеждается, что он не изменился после отказа.

| Метод | Исходное состояние / запрос | Ожидаемый HTTP | Какое событие не должно появиться |
| --- | --- | --- | --- |
| `repeatedPublicationDoesNotEmitAnotherEvent` | `PUBLISHED` → publish ещё раз | `409` | Новое `NEWS_PUBLISHED` для того же `newsId`. |
| `archivedNewsCannotBeRepublished` | `ARCHIVED` → publish | `409` | `NEWS_PUBLISHED`. |
| `draftCannotBeArchived` | `DRAFT` → archive | `409` | `NEWS_ARCHIVED`. |
| `repeatedArchivalDoesNotEmitAnotherEvent` | `ARCHIVED` → archive ещё раз | `409` | Новое `NEWS_ARCHIVED`. |
| `viewerCannotPublishAndEmitsNothing` | `DRAFT` → publish с JWT VIEWER | `403` | `NEWS_PUBLISHED`. |
| `missingTokenCannotPublishAndEmitsNothing` | `DRAFT` → publish без JWT | `401` | `NEWS_PUBLISHED`. |
| `nonexistentNewsEmitsNothing` | Несуществующий ID → publish | `404` | `NEWS_PUBLISHED`. |

Для повторной публикации/архивации прежнее успешное действие уже могло создать событие в этом же топике. `seekToEnd()` выполняется после подготовки исходного состояния, поэтому проверяется именно **новое** событие от повторного запроса.

## 8. Maven и GitHub Actions

В `pom.xml` Spring Kafka получает версию из dependency management Spring Boot 3.3.5. Для тестов добавлены `spring-boot-starter-test`, `testcontainers-postgresql`, официальный `testcontainers-kafka` и Awaitility. Testcontainers BOM фиксирует совместимую версию всех его модулей (`2.0.5`). `commons-lang3.version=3.18.0` устраняет бинарную несовместимость этой версии Testcontainers с более старой Commons Lang, которую иначе выбрал бы Spring Boot.

Профиль `kafka-it` запускает Maven Failsafe на классах с суффиксом `IT`. Maven Surefire в этом профиле пропускает существующие API/UI `*Tests`, потому что для них предусмотрены отдельные режимы запуска. JUnit 5 выполняет Kafka-тесты последовательно. Allure получает метки `@Epic`, `@Feature`, а также шаги ожидания/наблюдения из consumer.

Workflow `.github/workflows/kafka-integration-tests.yml` запускается при push или pull request с изменениями backend, а также вручную. На runner устанавливается Java 21 и выполняется:

```bash
mvn -B -f backend/pom.xml -Pkafka-it verify
```

GitHub Actions предоставляет Docker daemon; Testcontainers поднимает свои PostgreSQL и Kafka. Workflow **не запускает Docker Compose**. После тестов отчёты Failsafe и исходные Allure results загружаются как artifact `kafka-integration-test-results`.

## 9. Как запускать и изучать локально

Из папки `backend/`, при доступном Docker daemon:

```bash
mvn -B -Pkafka-it verify
```

Для запуска приложения из корня репозитория:

```bash
docker compose up -d --build
docker compose ps
docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --list
```

Ожидаются топики `news.published` и `news.archived`. При запуске backend из IntelliJ нужно передать `SPRING_KAFKA_BOOTSTRAP_SERVERS=localhost:9094`; для самих `*IT` тестов это не требуется, поскольку `@DynamicPropertySource` подставляет адрес контейнера.

Результаты Maven находятся в `backend/target/failsafe-reports/`, Allure results — в `backend/target/allure-results/`. При чтении кода удобно идти в порядке: `NewsServiceImpl` → `NewsEvent` → `NewsEventAfterCommitListener` → `NewsEventProducer` → `AbstractKafkaIntegrationTest` → `KafkaTestConsumer` → три тестовых класса.

## 10. Границы текущей реализации

- Kafka используется только для публикации событий. Production consumer, Kafka Streams и Transactional Outbox здесь отсутствуют.
- `AFTER_COMMIT` предотвращает отправку до commit, но не гарантирует доставку при сбое после commit.
- Негативные тесты доказывают отсутствие события только в настроенном временном окне.
- Локальные топики рассчитаны на один broker, одну replica и одну partition. Для production-кластера параметры нужно выбирать отдельно.
