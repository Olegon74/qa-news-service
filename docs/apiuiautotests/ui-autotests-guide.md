# UI Автотесты - Подробное руководство

## Архитектура UI тестов

UI тесты в проекте построены на основе Page Object Model и используют Selenide для взаимодействия с веб-элементами.

### Основные компоненты

1. **BaseConfiguration** - базовая конфигурация браузера и авторизации
2. **BaseUiTest** - базовый класс для всех UI тестов
3. **BasePage** - базовый класс для всех страниц
4. **PageFactory** - фабрика для создания экземпляров страниц
5. **Components** - переиспользуемые компоненты UI

## Структура UI тестов

```
ui/
├── config/
│   ├── BaseConfiguration.java      # Конфигурация браузера
│   ├── FeatureApiClient.java       # API клиент для UI тестов
│   └── BaseConfiguration.java      # Remote capabilities для Selenoid
├── helper/
│   └── BaseUiTest.java            # Базовый класс UI тестов
├── page/
│   ├── AuthPage.java              # Страница авторизации
│   ├── BasePage.java              # Базовая страница
│   ├── CreateTogglePage.java      # Страница создания тогла
│   ├── FeatureToggleManagementPage.java  # Главная страница управления тогглами
│   ├── PageFactory.java           # Фабрика страниц
│   └── component/
│       └── ToggleCardComponent.java  # Компонент карточки тогла
├── tests/
│   └── FeatureToggleCreationUiTests.java  # UI тесты создания тогглов
└── model/
    └── ExampleUiModel.java        # Модели данных для UI
```

## Базовый класс для UI тестов

Все UI тесты должны наследоваться от `BaseUiTest`:

```java
@ExtendWith({SpringContextExtension.class, DbExtension.class})
public class BaseUiTest extends BaseConfiguration {
    protected FeatureToggleManagementPage featureToggleManagementPage;
    protected FeatureApiClient featureApiClient;
    protected String toggleName;
    protected String description;
    protected static final ZoneId MOSCOW_ZONE = ZoneId.of("Europe/Moscow");

    @BeforeEach
    @Step("Подготовить UI-тест")
    protected void prepareUiTest() {
        featureToggleManagementPage = PageFactory.get(FeatureToggleManagementPage.class);
        featureApiClient = new FeatureApiClient();
        toggleName = ToggleDataGenerator.generateName();
        description = ToggleDataGenerator.generateDescription();
    }

    @AfterEach
    @Step("Очистить feature toggle, созданный текущим UI-тестом")
    protected void cleanupCreatedToggles() {
        // Очистка тестовых данных
    }
}
```

## Принципы написания UI тестов

### 1. Структура тестового класса

```java
@Epic("Фичи")
@Feature("UI") 
@Story("НазваниеТестовогоКласса")
@Tag("UI")
public class НазваниеТестовогоКлассаTests extends BaseUiTest {

    @Test
    @Tag("SMOKE")  // или другие теги: REGRESSION, INTEGRATION
    @AllureId("12345")  // Уникальный ID из TestRail или другой TMS
    @DisplayName("Понятное описание того, что делает тест")
    void methodName() {
        // Тест
    }
}
```

### 2. Паттерн Fluent API в тестах

Все действия в тестах должны выполняться через цепочку вызовов методов:

```java
@Test
@DisplayName("Создание включенного тогла без дат")
void shouldCreateEnabledToggleWithoutDates() {
    featureToggleManagementPage.openPage()
            .shouldBeOpened()
            .clickCreate()
            .shouldBeOpened()
            .shouldHaveAvailableControls()
            .fillName(toggleName)
            .fillDescription(description)
            .enableToggle()
            .submit()
            .shouldBeOpened()
            .shouldHaveActiveEnabledToggle(toggleName);
}
```

### 3. Генерация тестовых данных

Всегда используйте генераторы данных вместо хардкода:

```java
// ✅ Правильно
toggleName = ToggleDataGenerator.generateName();
description = ToggleDataGenerator.generateDescription();
LocalDate startDate = validStartDate();  // Метод из BaseUiTest
LocalDate endDate = validEndDate();

// ❌ Неправильно
String toggleName = "TEST_TOGGLE_123";
String description = "Test description";
```

### 4. Работа с датами

Используйте московскую временную зону для работы с датами:

```java
protected static final ZoneId MOSCOW_ZONE = ZoneId.of("Europe/Moscow");

protected static LocalDate validStartDate() {
    return LocalDate.now(MOSCOW_ZONE).plusDays(1);
}

protected LocalDate validEndDate() {
    return LocalDate.now(MOSCOW_ZONE).plusDays(3);
}
```

### 5. Аннотации Allure

Обязательно используйте аннотации для отчетности:

```java
@Epic("Фичи")           # Эпик в Allure
@Feature("UI")          # Фича
@Story("...")           # История (обычно имя класса)
@Tag("UI")              # Тег для фильтрации
@AllureId("59131")      # ID из TMS
@DisplayName("...")     # Человекочитаемое название
```

## Принципы создания Page Objects

### 1. Структура страницы

Каждая страница должна наследоваться от `BasePage` и содержать:

```java
public class ExamplePage extends BasePage {
    // Константы
    private static final String PAGE_PATH = "/page/example";
    
    // Локаторы элементов (private final)
    private final SelenideElement pageTitle = 
        $x("//h1[text()='Page Title']");
    private final SelenideElement submitButton = 
        $x("//button[@type='submit']");
    
    // Методы действий с аннотациями @Step
    @Step("Открыть страницу Example")
    public ExamplePage openPage() {
        open(PAGE_PATH);
        return this;
    }
    
    @Step("Проверить, что страница Example открыта")
    public ExamplePage shouldBeOpened() {
        shouldBeVisible(pageTitle);
        return this;
    }
    
    @Step("Нажать кнопку Submit")
    public NextPage clickSubmit() {
        clickWhenEnabled(submitButton);
        return PageFactory.get(NextPage.class);
    }
}
```

### 2. Локаторы XPath

Используйте продуманные XPath локаторы:

```java
// ✅ Хорошие локаторы
private final SelenideElement createToggleButton =
    $x("//button[@type='button' and normalize-space()='Создать']");

private final SelenideElement toggleNameInput =
    $x("//div[contains(@class, 'Modal-root')]//input[@name='name']");

// Для динамического текста используйте xpathLiteral()
private SelenideElement toggleCard(String toggleName) {
    return $x("//h6[normalize-space()=" + xpathLiteral(toggleName) + "]");
}
```

### 3. Методы проверок

Все методы проверок должны начинаться с `should`:

```java
@Step("Проверить, что элемент виден")
public ExamplePage shouldHaveVisibleElement() {
    shouldBeVisible(element);
    return this;
}

@Step("Проверить, что кнопка неактивна")
public ExamplePage shouldHaveDisabledButton() {
    submitButton.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
               .shouldBe(Condition.disabled, DEFAULT_TIMEOUT);
    return this;
}
```

### 4. Возвращаемые типы

- Методы действий на той же странице возвращают `this`
- Методы навигации возвращают новую страницу через `PageFactory.get()`
- Методы проверок возвращают `this`

## Компоненты UI

Для переиспользуемых частей интерфейса создавайте отдельные компоненты:

```java
public class ToggleCardComponent extends BasePage {
    private final String toggleName;
    
    public ToggleCardComponent(String toggleName) {
        this.toggleName = toggleName;
    }
    
    @Step("Проверить, что карточка тогла отображается: {this.toggleName}")
    public ToggleCardComponent shouldBeVisible() {
        shouldBeVisible(card());
        return this;
    }
    
    private SelenideElement card() {
        return $x("//h6[normalize-space()=" + xpathLiteral(toggleName) + "]"
                + "/ancestor::div[contains(@class, 'MuiBox-root')]");
    }
}
```

## Работа с формами

### Заполнение полей

```java
@Step("Заполнить название тогла: {name}")
public CreateTogglePage fillName(String name) {
    toggleNameInput.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
                   .shouldBe(Condition.enabled, DEFAULT_TIMEOUT)
                   .clear();
    toggleNameInput.setValue(name);
    return this;
}
```

### Работа с переключателями

```java
@Step("Включить свитч Включен")
public CreateTogglePage enableToggle() {
    if (!toggleEnabledCheckbox.is(Condition.checked)) {
        toggleEnabledSwitch.click();
    }
    toggleEnabledCheckbox.shouldBe(Condition.checked, DEFAULT_TIMEOUT);
    return this;
}
```

### Работа с датами

```java
@Step("Заполнить дату начала действия: {startDate}")
public CreateTogglePage fillStartDate(LocalDate startDate) {
    setDate(toggleStartDateInput, startDate);
    return this;
}

private void setDate(SelenideElement dateInput, LocalDate date) {
    String dateValue = date.format(DateTimeFormatter.ISO_LOCAL_DATE);
    
    executeJavaScript("""
        const input = arguments[0];
        const value = arguments[1];
        const valueSetter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
        valueSetter.call(input, value);
        input.dispatchEvent(new Event('input', { bubbles: true }));
        input.dispatchEvent(new Event('change', { bubbles: true }));
        """, dateInput, dateValue);
        
    dateInput.shouldHave(Condition.value(dateValue), DEFAULT_TIMEOUT);
}
```

## Конфигурация браузера

Конфигурация браузера выполняется в `BaseConfiguration`:

```java
@BeforeAll
void setUpOnce() {
    Configuration.remote = ConfigService.get("remote_url");
    Configuration.baseUrl = FEATURE_UI_URL;
    Configuration.browser = selenideBrowser(browser);
    Configuration.timeout = Long.parseLong(defaultIfBlank(ConfigService.get("timeout"), "15000"));
    Configuration.browserSize = ConfigService.get("browser_size");
    Configuration.headless = Boolean.parseBoolean(defaultIfBlank(ConfigService.get("headless"), "false"));
}
```

## Очистка данных

Каждый тест должен очищать созданные им данные:

```java
@AfterEach
@Step("Очистить feature toggle, созданный текущим UI-тестом")
protected void cleanupCreatedToggles() {
    if (!DbManager.isInitialized()) {
        return;
    }
    
    try {
        FeatureToggleCleanupHelper.cleanupFeatureToggleByName(toggleName);
    } catch (Exception e) {
        System.err.println("Не удалось удалить feature toggle '" + toggleName + "': " + e.getMessage());
    }
}
```

## Параллельное выполнение

UI тесты поддерживают параллельное выполнение. Конфигурация в профиле `parallel-ui`:

```xml
<systemPropertyVariables>
    <junit.jupiter.execution.parallel.enabled>true</junit.jupiter.execution.parallel.enabled>
    <junit.jupiter.execution.parallel.mode.default>concurrent</junit.jupiter.execution.parallel.mode.default>
    <junit.jupiter.execution.parallel.config.fixed.parallelism>3</junit.jupiter.execution.parallel.config.fixed.parallelism>
</systemPropertyVariables>
```

## Шаблон нового UI теста

```java
@Epic("Фичи")
@Feature("UI")
@Story("НовыеТесты")
@Tag("UI")
public class НовыеТестыTests extends BaseUiTest {

    @Test
    @Tag("SMOKE")
    @AllureId("новый_id")
    @DisplayName("Описание теста")
    void shouldDoSomething() {
        // Arrange - подготовка данных (уже в prepareUiTest)
        
        // Act & Assert - выполнение и проверка через Fluent API
        featureToggleManagementPage.openPage()
                .shouldBeOpened()
                // ... дальнейшие действия
                ;
    }
}
```

## Важные правила

1. **Всегда используйте уникальные тестовые данные** - генерируйте через ToggleDataGenerator
2. **Очищайте данные после тестов** - используйте cleanup методы
3. **Используйте Fluent API** - цепочки вызовов методов
4. **Добавляйте @Step аннотации** - для читаемых отчетов Allure
5. **Следуйте таймаутам** - используйте DEFAULT_TIMEOUT из BasePage
6. **Проверяйте состояние элементов** - visible, enabled перед взаимодействием
7. **Используйте правильные теги** - UI, SMOKE, REGRESSION и т.д.
8. **Московская временная зона** - для всех операций с датами
