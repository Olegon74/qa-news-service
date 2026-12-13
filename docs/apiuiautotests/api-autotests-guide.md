# API Автотесты - Подробное руководство

## Архитектура API тестов

API тесты построены на основе REST Assured и следуют паттерну Step Object с дополнительными слоями для построения запросов, валидации ответов и работы с клиентами.

### Основные компоненты

1. **BaseApiTest** - базовый класс для всех API тестов
2. **Clients** - HTTP клиенты для взаимодействия с API
3. **Steps** - классы с методами для выполнения действий и валидации
4. **RequestBuilders** - классы для построения запросов
5. **Models** - модели данных для запросов и ответов
6. **Assertions** - кастомные assertions для проверки ответов

## Структура API тестов

```
api/
├── clients/
│   ├── BaseApiTest.java           # Базовый класс API тестов
│   ├── BaseClient.java            # Базовый HTTP клиент
│   ├── BaseInnerClient.java       # Клиент для внутренних API
│   └── feature/
│       ├── FeatureInnerController.java    # Внутренний клиент feature API
│       └── ToggleControllerClient.java    # Клиент для toggle API
├── steps/
│   ├── SaveToggleSteps.java       # Шаги для создания тогглов
│   ├── UpdateToggleSteps.java     # Шаги для обновления тогглов
│   ├── GetToggleSteps.java        # Шаги для получения тогглов
│   └── ...                        # Другие step классы
├── requests/
│   └── ToggleRequestBuilder.java  # Построитель запросов для тогглов
├── models/
│   ├── ToggleModel.java           # Модель тоггла
│   └── PeriodModel.java           # Модель периода действия
├── response/
│   ├── ToggleResponse.java        # Ответ с тогглом
│   ├── ErrorResponse.java         # Ответ с ошибкой
│   └── ToggleHistoryResponse.java # Ответ с историей тоггла
├── assertions/
│   ├── AssertableResponse.java    # Обертка для ответов с assertions
│   ├── Condition.java             # Интерфейс условий
│   ├── Conditions.java            # Статические методы условий
│   └── conditions/
│       └── StatusCodeCondition.java # Условие для статус кодов
├── provider/
│   └── ToggleNegativeTestsProvider.java # Провайдер для параметризованных тестов
├── filter/
│   └── MaskingFilter.java         # Фильтр для маскировки чувствительных данных
└── tests/
    ├── SavingToggleTests.java     # Тесты создания тогглов
    ├── UpdatingToggleTests.java   # Тесты обновления тогглов
    └── ...                        # Другие тестовые классы
```

## Базовый класс для API тестов

Все API тесты должны наследоваться от `BaseApiTest`:

```java
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith({SpringContextExtension.class, DbExtension.class})
public class BaseApiTest {
    protected ToggleControllerClient toggleControllerClient;
    protected static final String NON_EXISTING_TOGGLE_ID = UUID.randomUUID().toString();

    @BeforeAll
    void setUp() {
        toggleControllerClient = new ToggleControllerClient();
    }

    @AfterEach
    void cleanupCreatedToggles() {
        if (!DbManager.isInitialized()) {
            return;
        }

        try {
            FeatureToggleCleanupHelper.cleanupFeatureTogglesForTestUser();
        } catch (Exception e) {
            System.err.println("Очистка после теста не удалась: " + e.getMessage());
        }
    }
}
```

## Принципы написания API тестов

### 1. Структура тестового класса

```java
@Epic("Фичи")
@Feature("API")
@Story("НазваниеТестовойФичи")
@Tag("API")
public class НазваниеТестовойФичиTests extends BaseApiTest {

    @Test
    @Tag("SMOKE")  // или REGRESSION, INTEGRATION
    @AllureId("12345")
    @DisplayName("Понятное описание теста")
    public void testMethodName() {
        // Arrange
        ToggleModel request = ToggleRequestBuilder.buildRequiredToggleRequest();
        
        // Act
        ToggleResponse response = toggleControllerClient.createToggle(request)
                .should(hasStatusCode(HttpStatus.SC_CREATED))
                .as(ToggleResponse.class);
        
        // Assert
        SaveToggleSteps.validateRequiredFields(response);
        SaveToggleSteps.assertRequiredFieldsMatchRequest(response, request);
    }
}
```

### 2. Использование клиентов

Клиенты инкапсулируют HTTP вызовы и возвращают `AssertableResponse`:

```java
public class ToggleControllerClient extends BaseClient {
    
    @Step("Создать новый тогл")
    public AssertableResponse createToggle(ToggleModel toggle) {
        return createToggle(toggle, true, true);
    }
    
    @Step("Создать новый тогл с настройками аутентификации")
    public AssertableResponse createToggle(ToggleModel toggle, boolean withToken, boolean withGatewayHeader) {
        RequestSpecification spec = getRequestSpec(withToken, withGatewayHeader);
        
        return new AssertableResponse(
            spec.body(toggle)
               .post("/toggles")
        );
    }
    
    @Step("Получить список тогглов")
    public AssertableResponse getToggles() {
        return new AssertableResponse(
            getRequestSpec()
                .get("/toggles")
        );
    }
}
```

### 3. Построение запросов

Используйте builder классы для создания тестовых данных:

```java
public class ToggleRequestBuilder {
    
    // Минимальный набор полей для создания тоггла
    public static ToggleModel buildRequiredToggleRequest() {
        return ToggleModel.builder()
                .name(ToggleDataGenerator.generateName())
                .description(ToggleDataGenerator.generateDescription())
                .enabled(false)
                .build();
    }
    
    // Тоггл с датами начала и окончания
    public static ToggleModel buildDefaultToggleRequest() {
        return ToggleModel.builder()
                .name(ToggleDataGenerator.generateName())
                .description(ToggleDataGenerator.generateDescription())
                .enabled(false)
                .period(PeriodModel.builder()
                        .start(ToggleDataGenerator.generatePeriodStartValid())
                        .end(ToggleDataGenerator.generatePeriodEndValid())
                        .build())
                .build();
    }
    
    // Включенный тоггл без периода
    public static ToggleModel buildEnabledToggleRequestWithNullPeriod() {
        return ToggleModel.builder()
                .name(ToggleDataGenerator.generateName())
                .description(ToggleDataGenerator.generateDescription())
                .enabled(true)
                .period(PeriodModel.builder()
                        .start(null)
                        .end(null)
                        .build())
                .build();
    }
}
```

### 4. Step классы для валидации

Step классы содержат методы валидации и assertions:

```java
public class SaveToggleSteps {
    
    @Step("Валидировать обязательные поля ответа")
    public static void validateRequiredFields(ToggleResponse response) {
        assertThat("ID не должен быть null", response.getId(), notNullValue());
        assertThat("Name не должен быть null", response.getName(), notNullValue());
        assertThat("Description не должен быть null", response.getDescription(), notNullValue());
        assertThat("Enabled не должен быть null", response.getEnabled(), notNullValue());
        assertThat("Active не должен быть null", response.getActive(), notNullValue());
        assertThat("CreatedBy не должен быть null", response.getCreatedBy(), notNullValue());
        assertThat("CreatedAt не должен быть null", response.getCreatedAt(), notNullValue());
    }
    
    @Step("Проверить соответствие полей ответа и запроса")
    public static void assertRequiredFieldsMatchRequest(ToggleResponse response, ToggleModel request) {
        assertThat("Name должен соответствовать запросу", 
                  response.getName(), equalTo(request.getName()));
        assertThat("Description должен соответствовать запросу", 
                  response.getDescription(), equalTo(request.getDescription()));
        assertThat("Enabled должен соответствовать запросу", 
                  response.getEnabled(), equalTo(request.getEnabled()));
    }
    
    @Step("Проверить состояние тоггла: enabled={enabled}, active={active}")
    public static void assertToggleState(ToggleResponse response, boolean enabled, boolean active) {
        assertThat("Enabled должен быть " + enabled, 
                  response.getEnabled(), equalTo(enabled));
        assertThat("Active должен быть " + active, 
                  response.getActive(), equalTo(active));
    }
    
    @Step("Проверить ошибки в ответе")
    public static void assertErrorResponseErrors(ErrorResponse errorResponse, List<String> expectedErrors) {
        assertThat("Количество ошибок должно совпадать", 
                  errorResponse.getErrors(), hasSize(expectedErrors.size()));
        
        for (String expectedError : expectedErrors) {
            assertThat("Ошибка должна присутствовать: " + expectedError,
                      errorResponse.getErrors(), hasItem(expectedError));
        }
    }
}
```

### 5. Кастомные assertions

Используйте `AssertableResponse` для fluent API:

```java
public class AssertableResponse {
    private final Response response;
    
    public AssertableResponse(Response response) {
        this.response = response;
    }
    
    public AssertableResponse should(Condition condition) {
        condition.check(response);
        return this;
    }
    
    public <T> T as(Class<T> clazz) {
        return response.as(clazz);
    }
    
    public <T> List<T> asList(Class<T> clazz) {
        return response.jsonPath().getList("", clazz);
    }
}

// Условия для проверок
public class Conditions {
    
    public static Condition hasStatusCode(int expectedCode) {
        return new StatusCodeCondition(expectedCode);
    }
    
    public static Condition hasContentType(String expectedContentType) {
        return response -> {
            String actualContentType = response.getContentType();
            if (!expectedContentType.equals(actualContentType)) {
                throw new AssertionError(String.format(
                    "Expected content type '%s' but was '%s'", 
                    expectedContentType, actualContentType));
            }
        };
    }
}
```

## Параметризованные тесты

Для негативных сценариев используйте провайдеры данных:

```java
public class ToggleNegativeTestsProvider {
    
    static Stream<Arguments> invalidNameProvider() {
        return Stream.of(
            arguments(null, List.of("toggleDTO.name: не должно равняться null")),
            arguments("", List.of("toggleDTO.name: размер должен находиться в диапазоне от 1 до 100")),
            arguments("test_invalid_name_exceeding_100_characters_limit...", 
                     List.of("toggleDTO.name: размер должен находиться в диапазоне от 1 до 100")),
            arguments("тест-кириллица", 
                     List.of("toggleDTO.name: доступны только латиница и символ подчеркивания"))
        );
    }
    
    static Stream<Arguments> invalidEnabledProvider() {
        return Stream.of(
            arguments("invalid_string", List.of("enabled: должно иметь значение true или false")),
            arguments(123, List.of("enabled: должно иметь значение true или false")),
            arguments(12.34, List.of("enabled: должно иметь значение true или false"))
        );
    }
}

// Использование в тестах
@ParameterizedTest
@AllureId("57385")
@MethodSource("ru.alfastrah.agentplatform.featureautotests.api.provider.ToggleNegativeTestsProvider#invalidNameProvider")
@DisplayName("Сохранение тогла с невалидным name, 'Negative'")
public void saveToggleWithInvalidName(String invalidName, List<String> expectedErrors) {
    ToggleModel toggleRequest = ToggleRequestBuilder.buildRequiredToggleRequest();
    toggleRequest.setName(invalidName);

    ErrorResponse errorResponse = toggleControllerClient.createToggle(toggleRequest)
            .should(hasStatusCode(HttpStatus.SC_BAD_REQUEST))
            .as(ErrorResponse.class);

    SaveToggleSteps.assertErrorResponseErrors(errorResponse, expectedErrors);
}
```

## Работа с датами

Для работы с датами используйте генераторы:

```java
// Валидная дата начала (завтра)
String startDate = ToggleDataGenerator.generatePeriodStartValid();

// Валидная дата окончания (через 5-10 дней)
String endDate = ToggleDataGenerator.generatePeriodEndValid();

// Дата на определенное количество дней от текущей
String specificDate = ToggleDataGenerator.generatePeriodDateAtStartOfDay(3);

// Использование в тестах
ToggleModel toggle = ToggleRequestBuilder.buildDefaultToggleRequest();
toggle.getPeriod().setStart(startDate);
toggle.getPeriod().setEnd(endDate);
```

## Базовые HTTP клиенты

Базовый клиент содержит общую логику для всех API клиентов:

```java
public class BaseClient {
    protected final RequestSpecification baseSpec;
    
    public BaseClient() {
        this.baseSpec = new RequestSpecBuilder()
                .setBaseUri(ConfigService.get("feature_url"))
                .setContentType(ContentType.JSON)
                .addFilter(new AllureRestAssured())
                .addFilter(new MaskingFilter())
                .build();
    }
    
    protected RequestSpecification getRequestSpec() {
        return getRequestSpec(true, true);
    }
    
    protected RequestSpecification getRequestSpec(boolean withToken, boolean withGatewayHeader) {
        RequestSpecification spec = given().spec(baseSpec);
        
        if (withToken) {
            spec = spec.header("Authorization", "Bearer " + getAccessToken());
        }
        
        if (withGatewayHeader) {
            spec = spec.header("x-gateway-user", ConfigService.get("cleanup.feature.insert_login"));
        }
        
        return spec;
    }
    
    private String getAccessToken() {
        // Логика получения токена
    }
}
```

## Модели данных

Используйте аннотации Jackson для маппинга:

```java
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ToggleModel {
    private String name;
    private String description;
    private Boolean enabled;
    private PeriodModel period;
}

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class PeriodModel {
    private String start;
    private String end;
}

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class ToggleResponse {
    private String id;
    private String name;
    private String description;
    private Boolean enabled;
    private Boolean active;
    private String createdBy;
    private String createdAt;
    private PeriodModel period;
}
```

## Очистка данных

Каждый тест должен очищать созданные данные:

```java
@AfterEach
void cleanupCreatedToggles() {
    if (!DbManager.isInitialized()) {
        return;
    }

    try {
        FeatureToggleCleanupHelper.cleanupFeatureTogglesForTestUser();
    } catch (Exception e) {
        System.err.println("Не удалось выполнить очистку: " + e.getMessage());
    }
}
```

## Вспомогательные методы

Базовый класс содержит полезные методы:

```java
// Получить список тогглов
protected List<ToggleResponse> getTogglesFromList() {
    return toggleControllerClient.getToggles()
            .should(hasStatusCode(HttpStatus.SC_OK))
            .asList(ToggleResponse.class);
}

// Найти тоггл по ID в списке
protected ToggleResponse getToggleFromList(String toggleId) {
    return getTogglesFromList().stream()
            .filter(toggle -> toggleId.equals(toggle.getId()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Тогл не найден: " + toggleId));
}

// Создать тоггл для тестов обновления
protected ToggleResponse createToggleForUpdateTests() {
    ToggleModel toggleRequest = ToggleRequestBuilder.buildRequiredToggleRequest();
    return createToggleForUpdateTests(toggleRequest);
}
```

## Шаблон нового API теста

```java
@Epic("Фичи")
@Feature("API") 
@Story("НоваяФичность")
@Tag("API")
public class НоваяФичностьTests extends BaseApiTest {

    @Test
    @Tag("SMOKE")
    @AllureId("новый_id")
    @DisplayName("Описание позитивного теста")
    public void shouldDoSomethingPositive() {
        // Arrange
        ToggleModel request = ToggleRequestBuilder.buildRequiredToggleRequest();
        
        // Act
        ToggleResponse response = toggleControllerClient.createToggle(request)
                .should(hasStatusCode(HttpStatus.SC_CREATED))
                .as(ToggleResponse.class);
        
        // Assert
        SaveToggleSteps.validateRequiredFields(response);
        SaveToggleSteps.assertRequiredFieldsMatchRequest(response, request);
    }
    
    @Test
    @AllureId("другой_id")
    @DisplayName("Описание негативного теста")
    public void shouldFailWithInvalidData() {
        // Arrange
        ToggleModel request = ToggleRequestBuilder.buildRequiredToggleRequest();
        request.setName(null); // Невалидные данные
        
        // Act & Assert
        ErrorResponse error = toggleControllerClient.createToggle(request)
                .should(hasStatusCode(HttpStatus.SC_BAD_REQUEST))
                .as(ErrorResponse.class);
        
        SaveToggleSteps.assertErrorResponseErrors(error, 
            List.of("toggleDTO.name: не должно равняться null"));
    }
}
```

## Важные правила

1. **Всегда используйте уникальные данные** - генерируйте через ToggleDataGenerator
2. **Очищайте данные после тестов** - в @AfterEach методах
3. **Используйте Step классы** - для переиспользования логики валидации  
4. **Fluent API** - цепочки вызовов через AssertableResponse
5. **Аннотации Allure** - @Step для каждого логического действия
6. **Разделение ответственности** - клиенты для HTTP, steps для валидации
7. **Параметризованные тесты** - для проверки множественных невалидных данных
8. **Правильные теги** - API, SMOKE, REGRESSION
9. **Московская временная зона** - для генерации дат
10. **Проверка всех слоев** - API ответ + данные в БД через getFromList