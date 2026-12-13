# Kafka в qa-news-service: файлы, классы и интеграционные тесты

<big>Это руководство объясняет, как приложение отправляет события в Kafka, какую роль играет каждый добавленный или изменённый файл и как 14 интеграционных тестов проверяют всю цепочку.</big>

## Как проходит одно событие

```text
POST /api/news/{id}/publish + JWT ADMIN
        ↓
NewsController → NewsServiceImpl
        ↓
Проверка DRAFT → сохранение PUBLISHED в PostgreSQL
        ↓
Внутреннее событие Spring NewsEvent
        ↓
Успешный commit транзакции PostgreSQL
        ↓
NewsEventAfterCommitListener → NewsEventProducer
        ↓
Kafka: topic news.published, key = строковый newsId, value = JSON
```

При архивации цепочка такая же: `PUBLISHED → ARCHIVED`, топик `news.archived`, тип события `NEWS_ARCHIVED`. При ошибке перехода статуса, отсутствии новости или отказе в доступе нового события быть не должно.

**Что означает HTTP `200`.** Изменение новости успешно зафиксировано в PostgreSQL, после чего приложение инициировало отправку. HTTP-ответ не является подтверждением, что Kafka broker уже сохранил запись: результат асинхронной доставки обрабатывается отдельно в producer.

## Короткий словарь

| Термин | Значение в этом проекте |
| --- | --- |
| Внутреннее событие Spring | Объект `NewsEvent`, переданный через `ApplicationEventPublisher` внутри приложения. Само по себе это ещё не Kafka-сообщение. |
| Producer | Код, который отправляет запись в Kafka: `NewsEventProducer` и используемый им `KafkaTemplate`. |
| Topic | Именованный поток записей Kafka: `news.published` или `news.archived`. |
| Record | Отдельная Kafka-запись с key (ID новости строкой) и value (JSON события). |
| Consumer | Код, читающий topic; в этом проекте он есть только в интеграционных тестах. |
| Partition и offset | Партиция — часть топика, offset — позиция записи в ней. Тестовый consumer устанавливает offset на конец до действия, которое должно создать событие. |

## Добавленные файлы backend

| Файл | Назначение |
| --- | --- |
| [`NewsEvent.java`](../../backend/src/main/java/com/example/qanewsservice/kafka/dto/NewsEvent.java) | Контракт JSON-события. |
| [`NewsTopicsConfig.java`](../../backend/src/main/java/com/example/qanewsservice/kafka/config/NewsTopicsConfig.java) | Описание топиков для автоматического создания Spring Kafka. |
| [`NewsEventProducer.java`](../../backend/src/main/java/com/example/qanewsservice/kafka/producer/NewsEventProducer.java) | Отправка записи в Kafka и обработка ошибок. |
| [`NewsEventAfterCommitListener.java`](../../backend/src/main/java/com/example/qanewsservice/kafka/producer/NewsEventAfterCommitListener.java) | Запуск отправки после успешного commit БД. |

### `NewsEvent.java` — содержимое сообщения

**Что это.** DTO события: форма данных, которые producer положит в `value` Kafka-записи. Это Java `record`, то есть компактный неизменяемый класс с конструктором и методами доступа вида `event.newsId()`. Он не является JPA entity и не создаёт таблицу в БД. Один record используется для обоих типов событий.

| Поле | Тип | Откуда берётся и зачем нужно |
| --- | --- | --- |
| `eventId` | `UUID` | Генерируется через `UUID.randomUUID()` при каждом успешном действии. Позволяет отличать два события одной новости. |
| `eventType` | `String` | Указывает действие: `NEWS_PUBLISHED` либо `NEWS_ARCHIVED`. |
| `newsId` | `Long` | Берётся у сохранённой новости. По нему тест сопоставляет сообщение и HTTP-запрос. |
| `title` | `String` | Название сохранённой новости на момент действия. |
| `status` | `NewsStatus` | Новый статус `PUBLISHED` или `ARCHIVED`; сериализуется строкой. |
| `occurredAt` | `Instant` | Время формирования события через `Instant.now()`. |
| `publishedAt` | `Instant` | Дата публикации из `News.publishedAt`; для архивации равна `null`. |
| `archivedAt` | `Instant` | Дата архивации из `News.archivedAt`; для публикации равна `null`. |

**Аннотация `@JsonInclude(JsonInclude.Include.NON_NULL)`** применяется ко всему record. Jackson не выводит поля со значением `null`: у события публикации нет `archivedAt`, у события архивации нет `publishedAt`. Это влияет на JSON, но не меняет Java-объект.

**Аннотация `@JsonFormat(shape = JsonFormat.Shape.STRING)`** стоит на трёх полях типа `Instant`. Она задаёт строковую форму даты для Jackson: `2026-11-14T12:00:00Z`. Без неё используемый Kafka serializer мог бы вывести числовой timestamp, не соответствующий контракту. `Instant` представляет конкретный момент времени; суффикс `Z` означает UTC.

**Как используется.** `NewsServiceImpl` создаёт `NewsEvent`, listener получает его после commit, а `NewsEventProducer` передаёт в `KafkaTemplate`. Key Kafka-записи не является полем DTO: producer задаёт его отдельно как `newsId.toString()`.

### `NewsTopicsConfig.java` — создание топиков

**Что это.** Конфигурационный класс Spring с двумя методами: `publishedTopic(...)` и `archivedTopic(...)`. Каждый возвращает объект `NewTopic`. `NewTopic` — описание нужного топика, а не сообщение Kafka. Spring Kafka `KafkaAdmin` при старте читает эти bean и создаёт топики в broker, если их ещё нет.

**Аннотация `@Configuration`** сообщает Spring, что класс содержит определения bean и должен быть обработан при запуске приложения. **`@Bean`** на методах помещает возвращённые `NewTopic` в Spring context. **`@Value("${app.kafka.topics.published}")`** и аналогичный параметр для архивации подставляют имена из `application.yml`.

`TopicBuilder.name(name).partitions(1).replicas(1).build()` задаёт имя, одну партицию и одну реплику. Одна реплика соответствует локальному Kafka broker из Compose и Testcontainers. Метод не создаёт топик вручную через сетевой вызов: регистрацию и создание выполняет `KafkaAdmin`.

### `NewsEventProducer.java` — отправка в брокер

**Что это.** Единственный production-класс, который непосредственно вызывает Kafka API. Он получает `KafkaTemplate<String, NewsEvent>` от Spring Boot. Первый параметр generic — тип key, второй — тип value. Методы `publishNewsPublishedEvent` и `publishNewsArchivedEvent` выбирают разные топики, затем вызывают общий приватный `send()`.

**Аннотация `@Component`** регистрирует класс как Spring bean, чтобы listener мог внедрить его через конструктор. **`@RequiredArgsConstructor`** Lombok создаёт конструктор для `final kafkaTemplate`; поэтому конструктор не написан вручную. **`@Slf4j`** Lombok добавляет поле `log` для сообщений об ошибках. **`@Value`** подставляет имена обоих топиков из конфигурации.

`kafkaTemplate.send(topic, event.newsId().toString(), event)` задаёт топик, key и value. Spring Kafka сериализует key строковым сериализатором, а value — JSON-сериализатором из `application.yml`. Возвращаемое значение — `CompletableFuture`: вызов инициирует отправку, а результат может прийти позже.

`whenComplete((result, failure) -> ...)` выполняется по завершении future. Если `failure != null`, ошибка асинхронной доставки пишется в лог. Внешний `try/catch` отдельно ловит синхронную ошибку при самом вызове `send()`, например невозможность получить метаданные broker. В журнал передаются `newsId`, `eventId`, `eventType` и исключение, без JWT и паролей.

Метод возвращает `void`: HTTP-клиент не ожидает успешной доставки сообщения в Kafka. Ограничения `max.block.ms`, `request.timeout.ms` и `delivery.timeout.ms` не допускают бесконечного ожидания внутри Kafka producer. После commit БД ошибка Kafka уже не может откатить сохранённую новость.

### `NewsEventAfterCommitListener.java` — момент отправки

**Что это.** Связующее звено между внутренним событием Spring и Kafka producer. Он не создаёт новость и не управляет транзакцией сам: его задача — получить готовый `NewsEvent` в правильный момент и направить в нужный топик через producer.

**`@Component`** регистрирует listener в Spring context. **`@RequiredArgsConstructor`** создаёт конструктор для `final NewsEventProducer producer`. **`@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)`** подписывает метод `onNewsEvent(NewsEvent event)` на события этого типа и откладывает вызов до успешного commit текущей транзакции. Если транзакция откатилась, метод не вызовется. Если события нет в транзакции, fallback здесь не включён и обработчик тоже не вызывается.

Внутри `switch` тип `NEWS_PUBLISHED` вызывает `producer.publishNewsPublishedEvent`, а `NEWS_ARCHIVED` — `producer.publishNewsArchivedEvent`. Неизвестный тип приводит к `IllegalArgumentException`.

**Предел гарантии.** `AFTER_COMMIT` обеспечивает порядок «commit БД → попытка отправки Kafka», но не атомарность двух систем. При сбое между этими шагами событие может потеряться. Для гарантированной доставки нужен отдельный механизм, например Transactional Outbox; сейчас его нет.

## Изменённые файлы приложения и инфраструктуры

| Файл | Что изменено |
| --- | --- |
| [`NewsServiceImpl.java`](../../backend/src/main/java/com/example/qanewsservice/service/impl/NewsServiceImpl.java) | В `publishNews` и `archiveNews` формируется внутреннее `NewsEvent`. |
| [`application.yml`](../../backend/src/main/resources/application.yml) | Адрес Kafka, сериализаторы, параметры producer и имена топиков. |
| [`pom.xml`](../../backend/pom.xml) | Spring Kafka, тестовые зависимости, Testcontainers BOM и профиль `kafka-it`. |
| [`docker-compose.yml`](../../docker-compose.yml) | Kafka KRaft, два клиентских listener, healthcheck и подключение backend. |
| [`.github/workflows/kafka-integration-tests.yml`](../../.github/workflows/kafka-integration-tests.yml) | Отдельная job GitHub Actions для Kafka-тестов. |

### `NewsServiceImpl.java` — бизнес-действия

**Что это.** Существующий сервис с бизнес-правилами новостей. Kafka добавлена только в два метода: `publishNews(id)` и `archiveNews(id)`. `createNews`, `updateNews`, чтение и удаление продолжили работать по прежним правилам и не создают Kafka-событий.

**Аннотации класса.** `@Service` регистрирует сервис в Spring context. `@RequiredArgsConstructor` создаёт конструктор для трёх `final` зависимостей: `NewsRepository`, `NewsMapper`, `ApplicationEventPublisher`. `@Override` на методах показывает, что они реализуют интерфейс `NewsService`.

**`@Transactional` на `publishNews` и `archiveNews`** открывает транзакцию БД на время бизнес-действия. При нормальном завершении Spring фиксирует её; при исключении выполняется rollback. Существующие методы чтения имеют `@Transactional(readOnly = true)`: это подсказка транзакционному слою, что они только читают данные. Аннотация на методах сервиса важна для `AFTER_COMMIT` listener: внутреннее событие должно быть опубликовано при активной транзакции.

`publishNews(id)` выполняет следующие шаги:

1. `findNews(id)` читает запись или выбрасывает `NewsNotFoundException`; API возвращает `404`.
2. Если статус не `DRAFT`, выбрасывает `InvalidNewsStatusException`; API возвращает `409`.
3. Устанавливает `PUBLISHED` и текущую дату `publishedAt` в UTC.
4. Вызывает `newsRepository.save(news)` и получает сохранённую сущность.
5. Создаёт `NewsEvent` с новым UUID, `NEWS_PUBLISHED`, ID, названием, статусом и датой публикации.
6. Передаёт объект в `eventPublisher.publishEvent(...)`, затем возвращает прежний по форме `NewsResponse`.

`archiveNews(id)` повторяет схему для перехода только из `PUBLISHED` в `ARCHIVED`; событие получает тип `NEWS_ARCHIVED` и `archivedAt`. При `404` или `409` код до `publishEvent(...)` не доходит.

**Почему `save()` не равно commit.** JPA работает внутри `@Transactional`. Изменения окончательно фиксируются после успешного выхода из транзакционного метода. `ApplicationEventPublisher` публикует *внутреннее событие Spring*, а не Kafka-запись. `NewsEventAfterCommitListener` откладывает реальный вызов Kafka до успешного commit.

В сущности `News` даты имеют тип `LocalDateTime` без часового пояса. Новые даты статусов создаются по UTC и обрезаются до микросекунд (`ChronoUnit.MICROS`) под точность PostgreSQL. Для Kafka они преобразуются в `Instant` через `ZoneOffset.UTC`; существующий формат REST-ответа не меняется.

### `application.yml` — настройки producer

**Что это.** Основной файл настроек Spring Boot. Добавленные свойства `spring.kafka` управляют подключением и producer, а `app.kafka.topics` задают имена бизнес-топиков. YAML не исполняет бизнес-логику: Spring Boot читает его при старте и настраивает Kafka-компоненты.

| Свойство | Значение | Как используется |
| --- | --- | --- |
| `spring.kafka.bootstrap-servers` | `${SPRING_KAFKA_BOOTSTRAP_SERVERS:localhost:9094}` | Адрес broker; часть после `:` внутри `${...}` — значение по умолчанию. |
| `spring.kafka.producer.key-serializer` | `StringSerializer` | Превращает key `newsId.toString()` в байты. |
| `spring.kafka.producer.value-serializer` | `JsonSerializer` | Превращает `NewsEvent` в JSON. |
| `spring.kafka.producer.acks` | `all` | Producer ждёт подтверждение согласно настройкам реплик broker. |
| `spring.kafka.producer.retries` | `3` | Ограничивает число повторов при некоторых ошибках отправки. |
| `delivery.timeout.ms` | `15000` | Общий предел времени доставки на стороне Kafka producer. |
| `request.timeout.ms` | `5000` | Предел ожидания ответа на запрос producer. |
| `max.block.ms` | `5000` | Предел блокировки вызова `send()` при ожидании метаданных/свободного буфера. |
| `app.kafka.topics.published` | `news.published` | Читают `NewsTopicsConfig` и `NewsEventProducer`. |
| `app.kafka.topics.archived` | `news.archived` | Читают те же классы для архивации. |

Параметры Kafka находятся внутри `spring.kafka.producer.properties`, поэтому передаются Kafka client как его собственные настройки. При запуске из IntelliJ адрес по умолчанию — `localhost:9094`; Compose задаёт переменную окружения `SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:9092`.

**Почему нет `KafkaProducerConfig.java`.** Spring Boot сам создаёт `ProducerFactory`, `KafkaTemplate` и `KafkaAdmin` из `spring.kafka`. Дополнительный конфигурационный Java-класс здесь дублировал бы встроенную автоконфигурацию.

### `pom.xml` — зависимости и отдельный режим тестирования

**Что это.** Maven-файл сборки backend. Он не содержит Java-аннотаций: здесь задаются версии, библиотеки и порядок запуска тестов. Родитель `spring-boot-starter-parent` управляет версиями библиотек для Spring Boot 3.3.5; версия Java проекта — 21.

| Добавление | Зачем нужно |
| --- | --- |
| `org.springframework.kafka:spring-kafka` | Production Kafka API: `KafkaTemplate`, `KafkaAdmin`, `NewTopic`. Аннотация `@TransactionalEventListener` относится к транзакционной инфраструктуре Spring, которая уже используется сервисом. |
| `spring-boot-starter-test` | Запуск настоящего приложения в тестах через `@SpringBootTest`, инфраструктура Spring Test. |
| `testcontainers-postgresql` | Временный PostgreSQL container и `PostgreSQLContainer`. |
| `testcontainers-kafka` | Временный Apache Kafka broker и современный `org.testcontainers.kafka.KafkaContainer`. |
| Testcontainers BOM `2.0.5` | Согласует версии Testcontainers-модулей между собой. |
| Awaitility `4.3.0` | Ограниченное ожидание асинхронных Kafka-событий и назначения партиций. |

`commons-lang3.version=3.18.0` добавлено из-за реальной бинарной несовместимости: Testcontainers 2.0.5 при старой версии Commons Lang падал на отсутствующем методе. Это свойство выбирает совместимую версию.

**Профиль `kafka-it`.** Maven Surefire в нём пропускает обычные `*Tests`, потому что существующие API/UI тесты используют другие профили. Maven Failsafe на фазах `integration-test` и `verify` выбирает `**/*IT.java`. Failsafe выполняет 14 Kafka-сценариев и делает сборку неуспешной при падении любого теста. Системное свойство JUnit отключает параллельный запуск Kafka-тестов. Результаты Allure направляются в `target/allure-results`.

### `docker-compose.yml` — локальный Kafka broker

**Что это.** Файл локальной инфраструктуры. Добавлен сервис `kafka` на образе `apache/kafka:3.8.0`. Compose поднимает его рядом с уже существующими `postgres`, `backend`, `frontend`. Сервис Kafka работает в режиме **KRaft**, без ZooKeeper.

`KAFKA_PROCESS_ROLES=broker,controller` означает, что один контейнер принимает клиентские сообщения и одновременно управляет кластером. `KAFKA_NODE_ID=1` задаёт ID узла; `KAFKA_CONTROLLER_QUORUM_VOTERS=1@kafka:9093` указывает участника controller quorum. Для одноброкерного окружения коэффициенты репликации служебных топиков поставлены в `1`.

`KAFKA_LISTENERS` открывает три listener: `INTERNAL` на `9092`, `CONTROLLER` на `9093`, `EXTERNAL` на `9094`. `KAFKA_LISTENER_SECURITY_PROTOCOL_MAP` задаёт для них PLAINTEXT в локальной среде. `KAFKA_INTER_BROKER_LISTENER_NAME=INTERNAL` выбирает внутренний адрес для связи broker, а `KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER` — listener controller.

**Почему два клиентских адреса:**

| Клиент | Адрес подключения | Что объявляет broker клиенту |
| --- | --- | --- |
| Backend внутри Docker-сети | `kafka:9092` | `kafka:9092` |
| Backend из IntelliJ на хосте | `localhost:9094` | `localhost:9094` |

`KAFKA_ADVERTISED_LISTENERS` сообщает клиенту адрес broker после первого подключения. Если backend внутри контейнера получил бы `localhost:9094`, он попытался бы подключиться к самому себе; поэтому ему выдаётся `kafka:9092`. Хостовому клиенту выдаётся `localhost:9094`. Compose публикует `9094:9094` на компьютере.

`healthcheck` запускает Kafka CLI и проверяет ответ broker. `backend.depends_on` ждёт здоровые Kafka и PostgreSQL; переменная `SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:9092` направляет backend на внутренний listener. Для интеграционных тестов этот Compose-файл не используется — их broker создаёт Testcontainers.

### `.github/workflows/kafka-integration-tests.yml` — CI

**Что это.** YAML-сценарий GitHub Actions, отдельный от уже существующего workflow API/UI. Здесь нет Java-аннотаций: ключи YAML определяют события запуска, среду и последовательность шагов.

`on.push.paths` и `on.pull_request.paths` запускают workflow при изменениях в `backend/**` либо самого workflow; `workflow_dispatch` разрешает ручной запуск. Job `kafka-integration-tests` работает на `ubuntu-latest` и имеет предел 30 минут.

Шаг `actions/checkout@v4` получает исходники. `actions/setup-java@v4` устанавливает Temurin Java 21 и включает Maven cache. Команда `mvn -B -f backend/pom.xml -Pkafka-it verify` запускает только Kafka-интеграционные тесты. `actions/upload-artifact@v4` с `if: always()` загружает Failsafe и Allure results даже при падении тестов, чтобы можно было изучить причину.

GitHub runner предоставляет Docker daemon; Testcontainers сами создают временные PostgreSQL и Kafka. Workflow не запускает `docker compose up` и не зависит от состояния локальной среды разработчика.

## Добавленные файлы тестов

| Файл | Назначение |
| --- | --- |
| [`AbstractKafkaIntegrationTest.java`](../../backend/src/test/java/com/example/qanewsservice/integration/kafka/base/AbstractKafkaIntegrationTest.java) | Контейнеры, приложение, динамические адреса, общие HTTP/БД методы. |
| [`KafkaTestConsumer.java`](../../backend/src/test/java/com/example/qanewsservice/integration/kafka/support/KafkaTestConsumer.java) | Независимое чтение реальных Kafka-записей и ожидание событий. |
| [`NewsPublishedKafkaIT.java`](../../backend/src/test/java/com/example/qanewsservice/integration/kafka/NewsPublishedKafkaIT.java) | Четыре проверки публикации. |
| [`NewsArchivedKafkaIT.java`](../../backend/src/test/java/com/example/qanewsservice/integration/kafka/NewsArchivedKafkaIT.java) | Три проверки архивации. |
| [`KafkaNegativeScenariosIT.java`](../../backend/src/test/java/com/example/qanewsservice/integration/kafka/KafkaNegativeScenariosIT.java) | Семь проверок отказов и отсутствия событий. |
| [`application-kafka-it.yml`](../../backend/src/test/resources/application-kafka-it.yml) | Тестовые настройки и таймауты. |

### `AbstractKafkaIntegrationTest.java` — основа каждого теста

**Что это.** Абстрактный родитель всех трёх тестовых классов. Его не запускают как самостоятельный тест: он готовит окружение и предоставляет повторно используемые методы. Настоящее приложение, настоящие PostgreSQL и Kafka запускаются автоматически. Docker Compose и локальная БД не нужны.

**Аннотации и их действие:**

| Аннотация | Где стоит | Что делает |
| --- | --- | --- |
| `@SpringBootTest(webEnvironment = RANDOM_PORT)` | На классе | Загружает полный Spring Boot context и запускает HTTP-сервер на свободном порту. Тесты проходят через реальные контроллеры, security, сервисы и repository. |
| `@ActiveProfiles("kafka-it")` | На классе | Подключает профиль `kafka-it` и файл `application-kafka-it.yml`. |
| `@DynamicPropertySource` | На статическом `containerProperties` | Перед созданием Spring context подставляет фактические адреса и учётные данные контейнеров вместо локальных значений. |
| `@LocalServerPort` | На поле `port` | Получает порт HTTP-сервера, выбранный для `RANDOM_PORT`. |
| `@Autowired` | На `JdbcTemplate` и `ObjectMapper` | Берёт готовые bean из Spring context: JDBC-доступ к тестовой БД и JSON parser. |
| `@Value` | На полях топиков и таймаутов | Читает значения из `application.yml` и тестового YAML; строки `10s`, `15s`, `3s`, `200ms` преобразуются в `Duration`. |
| `@BeforeEach` | На `loginAdmin()` | JUnit вызывает метод перед **каждым** тестовым методом в дочерних классах, чтобы получить свежий JWT ADMIN. |

**Жизненный цикл контейнеров.** Статические поля `POSTGRES` и `KAFKA` описывают временные контейнеры `postgres:16` и `apache/kafka:3.8.0`. Используется класс `org.testcontainers.kafka.KafkaContainer` из официального модуля `testcontainers-kafka`. Статический блок вызывает `Startables.deepStart(POSTGRES, KAFKA).join()` и дожидается их старта перед созданием приложения. Docker назначает свободные порты; адреса читаются через `getJdbcUrl()` и `getBootstrapServers()`. Контейнеры переиспользуются между тестовыми классами в одном JVM-запуске. Shutdown hook останавливает их при выходе JVM, Testcontainers Ryuk дополнительно очищает ресурсы.

**Что передаёт `containerProperties()`:** `spring.datasource.url`, `spring.datasource.username`, `spring.datasource.password` и `spring.kafka.bootstrap-servers`. Именно эти адреса использует тестовое приложение, поэтому ему не нужны `localhost:5432` или Compose Kafka на `localhost:9094`.

**Методы, которыми пользуются тесты:**

| Метод | Что делает и зачем |
| --- | --- |
| `login(username, password)` | Отправляет настоящий `POST /api/auth/login`, проверяет `200`, извлекает JWT. Готовый токен не хранится в коде теста. |
| `createDraft()` | Отправляет `POST /api/news` с JWT ADMIN; уникальный UUID в title отличает тестовые новости. Проверяет `201`, возвращает JSON новости. |
| `transition(id, action, token)` | Отправляет `POST /api/news/{id}/publish` или `/archive`. Если `token=null`, не добавляет Authorization — это нужно для проверки `401`. |
| `getNews(id)` | Делает настоящий `GET /api/news/{id}` под ADMIN; проверяет статус новости после действия или отказа. |
| `parse(response)` | Читает HTTP JSON через Jackson в `JsonNode`, чтобы тесты могли проверить поля. |
| `consumer(topic)` | Создаёт отдельный `KafkaTestConsumer` с адресом Testcontainers Kafka и таймаутами из профиля. |

`JdbcTemplate` в позитивных тестах читает строку `news` напрямую. Это отдельная проверка БД, независимая от REST-ответа. ADMIN и VIEWER создаются уже существующим `DataInitializer` внутри временной PostgreSQL. Изоляция между тестами достигается уникальными новостями и временными контейнерами; общий контейнер не означает общий `newsId` для разных сценариев.

### `KafkaTestConsumer.java` — контроль чтения Kafka

**Что это.** Вспомогательный класс только для тестов. Он не участвует в работе production backend. Внутри создаётся настоящий `KafkaConsumer<String, String>`, который подключается к Kafka Testcontainer и читает сообщения из заданного топика.

Consumer десериализует и key, и value как строки через `StringDeserializer`. Затем `ObjectMapper.readTree(record.value())` разбирает JSON в `JsonNode`. Так тест видит фактический JSON из Kafka и не использует production `NewsEvent` для десериализации: ошибка контракта не будет замаскирована одинаковой настройкой producer и test consumer.

**Настройки consumer.** `bootstrap.servers` берётся у контейнера, `group.id` уникален (`kafka-it-` плюс UUID), `auto.offset.reset=latest` выбирает конец при отсутствии сохранённой позиции, `enable.auto.commit=false` выключает автоматическую фиксацию offset. Уникальная группа нужна, чтобы прежний запуск тестов не задавал стартовый offset текущему тесту.

**Что делает конструктор перед HTTP-действием:**

1. Создаёт consumer и подписывается через `subscribe(List.of(topic))`.
2. С помощью Awaitility вызывает ограниченные `poll()` до получения `assignment()`: подписка сама по себе ещё не означает, что партиция назначена.
3. Вызывает `seekToEnd(assignment())`, затем `position()` для каждой партиции. `position()` завершает вычисление позиции до действия; иначе ленивое смещение могло бы вычислиться уже после отправки события и пропустить его.
4. Записывает в Allure шаг о готовности consumer. Если подготовка не удалась, закрывает consumer и пробрасывает ошибку.

**Метод `find(newsId, wait)`** вызывает `poll(wait)`, разбирает полученные JSON и возвращает только запись с нужным `newsId`. Сообщения других новостей игнорируются. Если JSON не разбирается, метод бросает `AssertionError`, а не молча пропускает повреждённый payload.

**Метод `awaitEvent(newsId, timeout)`** использует Awaitility и повторяет чтение до получения подходящей записи или истечения положительного таймаута. Возвращает внутренний `ObservedEvent` — record с Kafka key и разобранным JSON payload. Поэтому тест проверяет и тело сообщения, и key.

**Метод `assertNoEvent(newsId, observationWindow)`** вычисляет deadline и продолжает `poll()` до конца всего окна. Если хотя бы одна запись с этим `newsId` приходит в окне, выбрасывается `AssertionError` с `eventId`. Один пустой `poll()` не считается достаточным; `Thread.sleep()` не используется. В Allure записывается длительность окна. Это проверка отсутствия события **за ограниченное время**, а не математическое доказательство, что оно не придёт позднее.

Класс реализует `AutoCloseable`. Метод `close()` с аннотацией `@Override` закрывает KafkaConsumer. В тестах он используется через `try (KafkaTestConsumer consumer = ...)`, поэтому закрытие происходит и при успешном тесте, и при ошибке assertion.

### `NewsPublishedKafkaIT.java` — 4 позитивных проверки

**Что это.** Набор из четырёх независимых end-to-end проверок публикации. Класс наследует методы и контейнеры `AbstractKafkaIntegrationTest`; каждый тест создаёт новую DRAFT-новость, готовит consumer топика `news.published`, выполняет настоящий HTTP publish и проверяет реальную Kafka-запись.

**Аннотации.** `@Epic("QA News Service")` и `@Feature("Kafka news publication")` группируют тесты в отчёте Allure. `@Tag("KAFKA")` — метка JUnit 5, по которой тесты можно отбирать при необходимости. `@Test` на каждом методе говорит JUnit, что метод является отдельным тестом. Эти аннотации не отправляют события и не создают топики; они управляют тестовым запуском и отчётом.

1. **`successfulPublicationEmitsEvent` — основная цепочка.** Создаёт DRAFT и запоминает ID. До действия создаёт consumer. Делает `POST /api/news/{id}/publish` с ADMIN JWT и требует `200`. Из REST-ответа проверяет `PUBLISHED`, затем через `awaitEvent` ждёт сообщение с этим ID. В Kafka проверяет `NEWS_PUBLISHED`, тот же `newsId` и `PUBLISHED`. Этот тест доказывает, что HTTP → приложение → БД → producer → broker работают вместе.
2. **`eventPayloadHasCurrentTitleUuidAndUtcTimestamps` — контракт JSON.** Публикует отдельную новость и читает её событие. `UUID.fromString` проверяет формат `eventId`, title сравнивается с созданной новостью, статус должен быть `PUBLISHED`. `endsWith("Z")` и `Instant.parse` проверяют строковый формат UTC у `occurredAt` и `publishedAt`. `archivedAt` не должно присутствовать в JSON.
3. **`kafkaRecordKeyIsNewsId` — key отдельно от value.** После публикации сравнивает `ObservedEvent.key()` со строковым ID новости. Проверка нужна потому, что корректный `newsId` внутри JSON сам по себе не гарантирует правильный key Kafka-записи.
4. **`databaseAndKafkaAgreeOnPublication` — согласованность двух систем.** После получения сообщения читает строку `news` через `JdbcTemplate`: статус должен быть `PUBLISHED`, `published_at` заполнено. Значение PostgreSQL типа `Timestamp` переводится в `Instant` с UTC и сравнивается с `publishedAt` в Kafka. Отдельно проверяются тип и ID события. До микросекундной точности дата нормализуется при создании в сервисе.

### `NewsArchivedKafkaIT.java` — 3 позитивных проверки

**Что это.** Три end-to-end проверки события архивации. Каждый метод сначала через `createPublishedNews()` создаёт DRAFT и публикует её: архивировать черновик по бизнес-правилу нельзя. Затем создаётся consumer **топика `news.archived`** и только после его готовности отправляется archive-запрос. События предварительной публикации находятся в другом топике и не считаются результатом архивации.

**Аннотации.** `@Epic("QA News Service")` задаёт общую группу Allure, `@Feature("Kafka news archival")` — группу архивации. `@Tag("KAFKA")` помечает класс для JUnit, `@Test` отмечает каждый из трёх методов как отдельный тест. Класс наследует `@SpringBootTest` и подготовку окружения из базового класса.

1. **`successfulArchivalEmitsEvent` — основная цепочка.** Делает `POST /api/news/{id}/archive` с ADMIN JWT. Требует HTTP `200` и статус `ARCHIVED` в REST. Из Kafka получает `ObservedEvent`, проверяет key `String.valueOf(id)` и поля JSON: `eventType=NEWS_ARCHIVED`, правильный `newsId`, `status=ARCHIVED`, title равен актуальному title из REST-ответа.
2. **`archivePayloadHasUuidAndUtcTimestamps` — контракт JSON.** Проверяет UUID `eventId`, тип, ID, статус и обе даты: `occurredAt` и `archivedAt` должны быть строками ISO-8601 UTC с `Z`. Поле `publishedAt` в событии архивации отсутствует, хотя сама новость ранее была опубликована: это поле неприменимо к типу события.
3. **`databaseAndKafkaAgreeOnArchival` — согласованность БД и Kafka.** Читает из PostgreSQL `status` и `archived_at`, требует `ARCHIVED` и ненулевую дату. Конвертирует `Timestamp` БД в UTC `Instant` и сравнивает с `archivedAt` сообщения. Также проверяет ID и статус в Kafka.

### `KafkaNegativeScenariosIT.java` — 7 проверок отказов

**Что это.** Тесты случаев, в которых бизнес-действие запрещено, запрос не авторизован или новость не существует. Они проверяют не только HTTP-ошибку, но и отсутствие **новой** Kafka-записи для конкретной новости. Класс наследует те же контейнеры и HTTP-методы, что позитивные тесты.

**Аннотации.** `@Epic("QA News Service")` и `@Feature("Kafka negative scenarios")` группируют результаты в Allure. `@Tag("KAFKA")` помечает класс в JUnit; `@Test` на семи методах запускает каждый сценарий отдельно.

| Метод | Исходное состояние и запрос | Ожидаемый результат |
| --- | --- | --- |
| `repeatedPublicationDoesNotEmitAnotherEvent` | PUBLISHED → publish снова | `409`, статус без изменений, нет нового события публикации. |
| `archivedNewsCannotBeRepublished` | ARCHIVED → publish | `409`, нет события публикации. |
| `draftCannotBeArchived` | DRAFT → archive | `409`, нет события архивации. |
| `repeatedArchivalDoesNotEmitAnotherEvent` | ARCHIVED → archive снова | `409`, нет нового события архивации. |
| `viewerCannotPublishAndEmitsNothing` | DRAFT → publish с JWT VIEWER | `403`, статус DRAFT, нет события. |
| `missingTokenCannotPublishAndEmitsNothing` | DRAFT → publish без JWT | `401`, статус DRAFT, нет события. |
| `nonexistentNewsEmitsNothing` | Несуществующий ID → publish | `404`, нет события для этого ID. |

**Как работает общая проверка `assertRejectedWithoutEvent(...)`.** Она создаёт consumer нужного топика **до** запрещённого HTTP-действия; затем выполняет запрос и сверяет его статус с ожидаемым `409`, `403` или `401`. После этого повторно читает новость через REST и проверяет, что статус не изменился. Наконец, `assertNoEvent` наблюдает нужный `newsId` всё окно из конфигурации. Этот helper используется шестью сценариями с существующей новостью. Для несуществующего ID тест отдельно проверяет `404` и отсутствие события: читать статус этой новости невозможно.

**На каком слое запрос останавливается:**

- Повторная публикация и публикация архивной новости доходят до `NewsServiceImpl.publishNews`, но его проверка `status != DRAFT` выбрасывает исключение до создания события.
- Архивация DRAFT и повторная архивация доходят до `NewsServiceImpl.archiveNews`, но проверка `status != PUBLISHED` также прекращает действие до события.
- VIEWER получает `403` от Spring Security: роль не имеет права вызывать изменяющий endpoint. Метод сервиса не исполняется.
- Запрос без JWT получает `401` от настройки аутентификации Spring Security; до сервиса он также не доходит.
- Несуществующий ID приводит к `NewsNotFoundException` при `findNews(id)`; ответ `404` формируется до формирования Kafka-события.

**Как готовятся исходные статусы.** `publishedNews()` создаёт DRAFT и публикует её; `archivedNews()` затем архивирует. Эти подготовительные действия легально создают события. Consumer для отрицательной проверки создаётся **после** подготовки и ставится на конец топика, поэтому старые события не засчитываются как результат повторной операции.

**Зачем проверять весь интервал.** Асинхронное событие может прийти позже HTTP-ответа. Один пустой `poll()` ничего не доказывает. `assertNoEvent` читает Kafka все 3 секунды и падает, если появляется запись с нужным `newsId`. Другие новости игнорируются. Успех означает отсутствие события в этом окне, но не исключает отправку за его пределами.

### `application-kafka-it.yml` — настройка ожиданий

**Что это.** Конфигурационный YAML, который Spring Boot загружает при активном профиле `kafka-it`. Это не Java-класс и аннотаций в нём нет; его значения попадают в поля базового класса через `@Value`. Изменив длительности здесь, можно настроить чувствительность тестов без изменения Java-кода.

| Свойство | Значение | Для чего |
| --- | --- | --- |
| `assignment-timeout` | `10s` | Максимум ожидания назначения партиции consumer. |
| `positive-timeout` | `15s` | Максимум ожидания нужного Kafka-события. |
| `negative-observation-window` | `3s` | Полный период проверки отсутствия нового события. |
| `poll-interval` | `200ms` | Интервал опроса Kafka. |

`assignment-timeout` ограничивает ожидание готовности подписки, `positive-timeout` — получение ожидаемого сообщения. `negative-observation-window` задаёт **полное** время наблюдения, а `poll-interval` — длительность одного опроса/интервал повторов. Эти величины имеют разные роли: увеличение `poll-interval` не означает увеличение всего окна.

Профиль также задаёт `spring.jpa.show-sql=false`, снижает подробность логов Kafka и включает `spring.kafka.admin.fail-fast=true`, чтобы проблема с broker выявлялась при старте приложения. Адреса PostgreSQL и Kafka в этом файле не хардкодятся: их передаёт `@DynamicPropertySource` из запущенных контейнеров.

## Как запустить и проверить результат

Для локального приложения из корня репозитория:

```sh
docker compose up -d --build
docker compose ps
docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --list
```

Для изолированных тестов из каталога `backend/` нужны Java 21, Maven и работающий Docker daemon:

```sh
mvn -B -Pkafka-it verify
```

Отчёты будут в `backend/target/failsafe-reports/`, исходные данные Allure — в `backend/target/allure-results/`. Тестам не нужны запущенные сервисы Compose и фиксированные порты.

**Ограничение негативных тестов:** успешная проверка означает отсутствие события с конкретным `newsId` в течение настроенных 3 секунд. Она не доказывает невозможность очень поздней отправки. Аналогично `AFTER_COMMIT` задаёт правильный порядок БД → Kafka, но не гарантирует доставку при сбое после commit.

Краткая инструкция по ручному и автоматическому запуску в GitHub Actions — в [kafka-ci-guide-ru.md](kafka-ci-guide-ru.md). Более подробный разбор последовательности вызовов есть в [kafka-code-walkthrough-ru.md](kafka-code-walkthrough-ru.md).
