# Памятка по API-автотестам Agent Hub

Дата анализа: 2026-07-31.

Источники анализа:
- текущий проект `C:\Users\Mi\IdeaProjects\agent-hub-autotests`;
- локальные инструкции `CLAUDE.md`, `docs/api-autotests-guide.md`, `docs/data-generation-guide.md`, `docs/configuration-and-run-guide.md`;
- эталонный проект `C:\Users\Mi\IdeaProjects\feature-autotests`.

Эта памятка нужна как рабочая "память" для последующего написания API-автотестов в `agent-hub-autotests`.

## Общий стек

- Java 21, Maven, JUnit 5.
- REST Assured для API-клиентов.
- Allure: `@Epic`, `@Feature`, `@Story`, `@Step`, `@AllureId`.
- Jackson + Lombok для моделей запросов и ответов.
- Spring Boot/Spring Cloud/Vault для конфигурации.
- HikariCP + PostgreSQL для подготовки и очистки данных.
- Maven-профиль `parallel-api` запускает тесты с тегом `@Tag("API")`; параллельность API отключена.

## Структура API-слоя

Базовая структура из `feature-autotests` сохранена, но домен заменен на Agent Hub:

```text
src/test/java/ru/alfastrah/agentplatform/agenthubautotests/
├── api/
│   ├── assertions/      # AssertableResponse, Condition, Conditions
│   ├── clients/         # BaseApiTest, BaseClient, BaseInnerClient, domain controllers
│   ├── filter/          # MaskingFilter
│   ├── models/          # модели request body
│   ├── provider/        # MethodSource для параметризованных негативных тестов
│   ├── requests/        # builders для валидных и raw-запросов
│   ├── response/        # модели ответов и ошибок
│   ├── steps/           # статические Step Object assertions
│   └── tests/           # JUnit API test classes
├── config/              # ConfigService
├── db/                  # DbManager, DbExtension, cleanup helpers
├── generation/          # генераторы тестовых данных
└── spring/              # Spring test context
```

При добавлении нового API-сценария сначала ищи аналогичный слой и класс. HTTP-вызовы не должны жить в тестах, проверки не должны жить в клиентах.

## BaseApiTest

Все API-тесты наследуются от `BaseApiTest`.

Текущий `BaseApiTest` для Agent Hub:
- `@TestInstance(TestInstance.Lifecycle.PER_CLASS)`;
- `@ExtendWith({SpringContextExtension.class, DbExtension.class})`;
- инициализирует `UserRolesController` в `@BeforeAll`;
- чистит `company_user_role` перед каждым тестом и после каждого теста;
- при недоступной БД или ошибке очистки бросает `TestAbortedException`, потому что изоляция данных обязательна;
- содержит helper `getCompanyUserRole()` для контрольного GET после создания.

Отличие от `feature-autotests`: там основной helper был под toggles и очистка была после теста; в Agent Hub очистка выполняется до и после теста, потому что тестовый пользователь один и запись в `company_user_role` должна быть гарантированно удалена.

## API-клиенты

`BaseClient`:
- берет `agenthub_url` и `agenthub_inner_url` из `ConfigService`;
- строит общий `baseRequestSpec`: base URI, relaxed HTTPS, JSON content type, `MaskingFilter`, логирование;
- строит `baseResponseSpec` с логированием;
- получает `accessToken` через Keycloak password flow: `keycloak.username`, `keycloak.password`, `client_id`, `client_secret`, `grant_type`, `keycloak_url`.

`BaseInnerClient`:
- использует `agenthub_inner_url`;
- нормализует URL, если он заканчивается на `/tabs`;
- получает token через client credentials;
- предпочитает inner-ключи `client_id_inner`, `client_secret_inner`, `grant_type_inner`, `scope_inner`, `keycloak_url_inner`, но умеет падать обратно на обычные ключи.

Domain controller:
- наследуется от `BaseClient` или `BaseInnerClient`;
- содержит константу пути endpoint, например `USER_ROLES_PATH = "/agent-hub-api/user-roles"`;
- каждый публичный метод помечается `@Step`;
- возвращает `AssertableResponse`;
- имеет overload с флагами `withAuth` и `withGatewayUser` для негативных проверок;
- добавляет `spec.auth().oauth2(accessToken)` только если `withAuth = true`;
- добавляет `x-gateway-user` только если сценарий требует gateway header.

Для Agent Hub `x-gateway-user` нельзя копировать как простой JSON `{"roles":[...]}` из feature-проекта. В `UserRolesController` он собирается через `common-models`: `GatewayUser`, `PersonalData`, `AgentData`, `EncodedDictionary`, `GatewayJsonUtils.getJson(...)`. Есть отдельный сценарий `staff=false` через `createUserRoleWithNonStaffGatewayUser`.

Пустые заготовки сейчас есть в `AgentController`, `AgentInnerController`, `CuratorController`, `LimitDiscountController`, `UserRolesInnerController`. При реализации новых endpoints их надо оформлять по тому же controller-паттерну.

## AssertableResponse и Conditions

Клиенты возвращают `AssertableResponse`, чтобы тест выглядел единообразно:

```java
CompanyUserRoleResponse response = userRolesController.createUserRole(request)
        .should(hasStatusCode(HttpStatus.SC_CREATED))
        .as(CompanyUserRoleResponse.class);
```

Текущий `AssertableResponse` оборачивает `ValidatableResponse` и поддерживает:
- `should(...)` / `shouldHave(...)`;
- `as(Class<T>)`;
- `asList(Class<T>)`;
- `as(String jsonPath, Class<T>)`;
- `asList(String jsonPath, Class<T>)`;
- `raw()` / `asResponse()`.

`Conditions` сейчас содержит только `hasStatusCode(...)`. Новые conditions можно добавлять туда же, но не стоит дублировать проверки бизнес-полей в HTTP-клиенте.

## Модели и responses

Request model:
- `@Data`, `@Builder`, `@NoArgsConstructor`, `@AllArgsConstructor`;
- `@JsonInclude(JsonInclude.Include.NON_NULL)`;
- enum использовать для валидных enum-полей.

Response model:
- `@Data`;
- `@JsonIgnoreProperties(ignoreUnknown = true)`, чтобы тесты не ломались от дополнительных полей;
- поля ответа хранить в типах, которые реально возвращает API. В Agent Hub `CompanyUserRoleModel.userRole` это `UserRoleType`, а `CompanyUserRoleResponse.userRole` это `String`.

Для негативных тестов с неверным типом поля не пытайся протолкнуть значение через typed model. Делай raw body через `Map<String, Object>` в request builder.

## Request builders

Builders живут в `api/requests`.

Текущий `UserRoleRequestBuilder`:
- строит валидные запросы для `EXECUTIVE`, `CURATOR`, `FRONT`;
- использует `UserRoleDataGenerator` для position и валидных encrypted ids;
- содержит общий `buildUserRoleRequest(...)`;
- содержит raw `buildUserRoleBody(...)` для негативных проверок типов, null и пустых строк.

Правило: в тестовом методе не собирать большие body руками. Тест должен брать валидный объект из builder и менять только поле, которое проверяется, либо брать raw body из builder для type-validation сценария.

## Генерация данных

Все динамические значения выносятся в `generation`.

В Agent Hub `UserRoleDataGenerator`:
- использует `Faker(Locale.ENGLISH)`;
- генерирует `position`, UUID для несуществующих id, invalid role;
- содержит `MAX_POSITION_LENGTH = 150`;
- хранит списки валидных encrypted `channelSaleId` и `departmentId` отдельно для dev и prelive/preproduction;
- определяет окружение через `System.getProperty("env", "development")`.

В `feature-autotests` для дат используется `Europe/Moscow` и формат `yyyy-MM-dd'T'HH:mm:ss`. Если в Agent Hub появятся поля дат, использовать этот же принцип: не `LocalDate.now()` без zone, а явная бизнес-зона.

Не хардкодить уникальные тестовые значения в тестах. Допустимые бизнес-константы и валидные справочные id должны жить в генераторе или отдельном helper, а не внутри test method.

## Step Objects

Step-классы живут в `api/steps`.

Правила:
- класс final/utility style: private constructor, статические методы;
- каждый публичный метод с `@Step`;
- сначала `validateRequiredFields(...)`, потом проверки соответствия request/response;
- для нескольких проверок использовать `assertAll`, чтобы видеть полный набор расхождений;
- строки проверять через helper `assertNotNullAndNotBlank`;
- ошибки сравнивать отсортированными списками, если порядок от API не является частью контракта;
- отдельные методы для частых сценариев: duplicate conflict, not found, bad request, state flags.

Текущий пример Agent Hub:
- `CompanyUserRoleSteps.validateRequiredFields(...)`;
- `assertCreateResponseMatchesRequest(...)`;
- `assertGetResponseMatchesCreatedResponse(...)`;
- `assertBadRequest(...)`;
- `assertDuplicateConflict(...)`.

## Providers

Провайдеры негативных данных живут в `api/provider`.

Текущий стиль Agent Hub:

```java
@ParameterizedTest(name = "{0}")
@MethodSource("ru.alfastrah.agentplatform.agenthubautotests.api.provider.UserRoleNegativeTestsProvider#invalidPositionProvider")
void saveUserRoleWithInvalidPosition(String caseName, Object invalidPosition, List<String> expectedErrors) {
    ...
}
```

Provider возвращает `Stream<Arguments>`, где первый аргумент - читаемое имя кейса. Это полезно для отчета и диагностики.

Expected errors должны совпадать с контрактом API точно. Для ошибок с динамическими значениями собирать строку через константу генератора, как сделано для расшифровки ids.

## Структура тестового класса

Класс:
- `@Epic("<домен>")`;
- `@Feature("API")`;
- `@Story("<ClassName>")`;
- `@Tag("API")`;
- `extends BaseApiTest`.

Методы:
- `@Test` или `@ParameterizedTest`;
- `@Tag("SMOKE")` для основных happy path;
- `@Tag("Positive")` или `@Tag("Negative")`;
- `@AllureId` добавлять для новых тестов, даже если часть текущих Agent Hub тестов пока без него;
- `@DisplayName` на русском с бизнес-смыслом.

Типовой positive flow:
1. Arrange: получить request из builder.
2. Act: вызвать controller method.
3. Assert HTTP: `.should(hasStatusCode(...))`.
4. Deserialize: `.as(ResponseClass.class)`.
5. Assert business fields через steps.
6. Если объект создается или меняется, проверить последующее состояние через GET/list/inner endpoint/БД.

Типовой negative flow:
1. Начать с валидного request или raw body.
2. Изменить только проверяемое поле.
3. Проверить ожидаемый HTTP status.
4. Проверить error response через step.

Обязательные негативные семейства для endpoints, где применимо:
- без access token;
- без `x-gateway-user`;
- `x-gateway-user` с неподходящим пользователем/ролями/staff;
- невалидные enum/string/id поля;
- null/empty поля;
- дубли;
- несуществующий id;
- нарушение бизнес-правил.

## Текущее покрытие Agent Hub

Сейчас реализован основной API-класс `SavingCompanyUserRoleTests`.

Покрыто:
- создание `company_user_role` с ролями `CURATOR`, `EXECUTIVE`, `FRONT`;
- проверка ответа создания;
- контрольный GET `/agent-hub-api/user-roles` после создания;
- дубли для всех трех ролей;
- невалидные `position`, `userRole`, `channelSaleId`, `departmentId`;
- `staff=false` в `x-gateway-user`;
- отсутствие access token;
- отсутствие `x-gateway-user`.

При расширении покрытия для Agent Hub ориентироваться на feature-проект, где сценарии разделены по операциям: save, get list, update, archive, change activity, inner status, history. Для Agent Hub аналогично лучше заводить отдельные классы под операции, когда появится больше endpoints.

## БД и очистка

`DbExtension`:
- инициализирует Spring context и `DbManager`;
- держит общий lifecycle подключения;
- закрывает datasource после всех тестовых контекстов.

`DbManager`:
- читает `db.jdbc_url`, `db.username`, `db.password`, `db.schema`;
- поддерживает pool settings: `db.pool.maxSize`, `db.pool.minIdle`, `db.pool.idleTimeoutMs`, `db.pool.connTimeoutMs`;
- добавляет `ApplicationName`, если задан.

`CompanyUserRoleCleanupHelper`:
- удаляет из `"agent-platform".agent_hub.company_user_role`;
- фильтрует по `login`;
- login берется из `cleanup.feature.insert_login`, fallback `synt_autotest_90`;
- текущее имя ключа `cleanup.feature.insert_login` историческое, не переименовывать без общей правки конфигов.

Новые stateful tests должны иметь понятную очистку. Если endpoint создает записи в других таблицах, добавить отдельный cleanup helper и подключить его в `BaseApiTest` или локально в конкретном тестовом классе.

## Конфигурация и запуск

Основные properties:
- `agenthub_url`;
- `agenthub_inner_url`;
- `keycloak_url`;
- `client_id`;
- `grant_type`;
- `scope_inner`;
- `grant_type_inner`;
- `keycloak_url_inner`;
- `agenthub_ui_url`;
- `db.*`;
- `cleanup.feature.insert_login`;
- секреты: `KEYCLOAK_USERNAME`, `KEYCLOAK_PASSWORD`, `KEYCLOAK_SHELL_TEAM_SECRET`, `KEYCLOAK_INNER_SHELL_TEAM_SECRET`, `DB_USERNAME`, `PG_PASSWORD`.

Запуск:

```bash
mvn test -Pparallel-api
mvn test -Pparallel-api -Denv=development
mvn test -Pparallel-api -Denv=preproduction
mvn test -Pparallel-api -Dtest=SavingCompanyUserRoleTests
mvn test -Pparallel-api -Dtest=SavingCompanyUserRoleTests#saveCuratorUserRole
```

Локальный запуск требует доступов к Keycloak, Vault/переменным окружения и БД. Если их нет, тесты API могут не стартовать из-за обязательной инициализации БД.

## Перенос паттернов из feature-autotests

Что можно переносить:
- layered architecture;
- `AssertableResponse` flow;
- `BaseClient`/`BaseInnerClient` token setup;
- controller overloads для auth/header negative scenarios;
- static Step Object assertions;
- builders + generators;
- providers для негативных data-driven тестов;
- обязательную очистку созданных данных.

Что нельзя копировать буквально:
- package `featureautotests` вместо `agenthubautotests`;
- property keys `feature_url`, `feature_inner_url`;
- пути `/feature-api/...`;
- простое значение `x-gateway-user = {"roles":[5203]}`;
- toggle-specific модели, ошибки и business rules;
- cleanup таблиц feature toggle.

Документация в `docs/api-autotests-guide.md` местами еще использует toggle-примеры. Считать ее архитектурным шаблоном, а не точным Agent Hub контрактом.

## Чеклист для нового API-теста

1. Найти endpoint в swagger/контракте и ближайший существующий тест.
2. Добавить или расширить controller в `api/clients/agenthub`.
3. Для public endpoint добавить auth + `x-gateway-user`; для inner endpoint использовать `BaseInnerClient`.
4. Добавить request model или raw body builder.
5. Добавить response/error model с `@JsonIgnoreProperties(ignoreUnknown = true)`.
6. Добавить генераторы валидных и невалидных данных.
7. Добавить step assertions, не размещая business assertions в test method.
8. Добавить provider для набора однотипных негативных кейсов.
9. В тесте использовать Arrange/Act/Assert flow и `AssertableResponse`.
10. Проверить последующее состояние через GET/inner/БД, если сценарий меняет данные.
11. Обеспечить очистку данных.
12. Запустить targeted Maven command, если есть доступы к окружению.

## Антипаттерны

- HTTP-вызовы напрямую в test method.
- Assertions внутри API-клиента.
- Большой JSON body руками в тесте.
- Невалидные типы через typed model вместо `Map<String, Object>`.
- Хардкод уникальных тестовых данных в тесте.
- Игнорирование ошибок cleanup.
- Сравнение списков errors без учета порядка, если порядок не контрактный.
- Использование системной timezone для бизнес-дат.
- Новый API-тест без `@Tag("API")`, `@DisplayName`, Allure-разметки и понятного имени метода.
