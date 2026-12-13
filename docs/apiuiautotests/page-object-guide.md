# Page Object Model - Детальное руководство

## Архитектура Page Object Model в проекте

Проект использует классический паттерн Page Object Model с несколькими улучшениями для удобства и читаемости тестов.

### Иерархия классов

```
BasePage (базовая функциональность)
├── AuthPage (авторизация)
├── FeatureToggleManagementPage (главная страница)
├── CreateTogglePage (создание тогла)
└── Components/
    └── ToggleCardComponent (компонент карточки)
```

## BasePage - Базовый класс страниц

Все страницы наследуются от `BasePage`, который содержит общую функциональность:

```java
public class BasePage {
    protected static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(25);

    // Безопасный клик по элементу
    protected void clickWhenEnabled(SelenideElement element) {
        element.shouldBe(Condition.exist, DEFAULT_TIMEOUT)
                .shouldBe(Condition.visible, DEFAULT_TIMEOUT)
                .shouldBe(Condition.enabled, DEFAULT_TIMEOUT)
                .scrollIntoView(true)
                .click();
    }

    // Проверка видимости элемента
    protected void shouldBeVisible(SelenideElement element) {
        element.shouldBe(Condition.exist, DEFAULT_TIMEOUT)
                .shouldBe(Condition.visible, DEFAULT_TIMEOUT);
    }

    // Проверка размера коллекции
    protected void shouldHaveCollectionSize(ElementsCollection elements, int expectedCount) {
        elements.shouldHave(CollectionCondition.size(expectedCount), DEFAULT_TIMEOUT);
    }

    // Безопасное экранирование текста для XPath
    protected String xpathLiteral(String value) {
        if (!value.contains("'")) {
            return "'" + value + "'";
        }
        if (!value.contains("\"")) {
            return "\"" + value + "\"";
        }
        
        StringBuilder concat = new StringBuilder("concat(");
        String[] parts = value.split("'");
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                concat.append(", \"'\", ");
            }
            concat.append("'").append(parts[i]).append("'");
        }
        return concat.append(")").toString();
    }
}
```

## Структура Page Object класса

### Шаблон страницы

```java
public class ExamplePage extends BasePage {
    // 1. Константы пути страницы
    private static final String EXAMPLE_PAGE_PATH = "/page/example";
    
    // 2. Форматтеры дат (если нужны)
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE;
    
    // 3. Локаторы элементов (private final)
    private final SelenideElement pageTitle =
            $x("//h1[contains(@class, 'page-title') and text()='Example Page']");
    private final SelenideElement loadingIndicator =
            $x("//div[contains(@class, 'loading')]");
    private final SelenideElement nameInput =
            $x("//input[@name='name']");
    private final SelenideElement submitButton =
            $x("//button[@type='submit' and normalize-space()='Submit']");
    private final SelenideElement cancelButton =
            $x("//button[@type='button' and normalize-space()='Cancel']");
    
    // 4. Методы навигации
    @Step("Открыть страницу Example")
    public ExamplePage openPage() {
        open(EXAMPLE_PAGE_PATH);
        return this;
    }
    
    // 5. Методы проверок состояния страницы
    @Step("Проверить, что страница Example загрузилась")
    public ExamplePage shouldBeOpened() {
        shouldBeVisible(pageTitle);
        loadingIndicator.shouldNotBe(Condition.visible, DEFAULT_TIMEOUT);
        return this;
    }
    
    // 6. Методы взаимодействия с элементами
    @Step("Заполнить имя: {name}")
    public ExamplePage fillName(String name) {
        nameInput.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
                 .shouldBe(Condition.enabled, DEFAULT_TIMEOUT)
                 .clear();
        nameInput.setValue(name);
        return this;
    }
    
    // 7. Методы навигации на другие страницы
    @Step("Отправить форму")
    public NextPage submit() {
        clickWhenEnabled(submitButton);
        return PageFactory.get(NextPage.class);
    }
    
    @Step("Отменить действие")
    public PreviousPage cancel() {
        clickWhenEnabled(cancelButton);
        return PageFactory.get(PreviousPage.class);
    }
}
```

## Принципы создания локаторов

### 1. Стратегия XPath локаторов

Используйте устойчивые к изменениям локаторы:

```java
// ✅ Хорошие локаторы
private final SelenideElement createButton =
    $x("//button[@type='button' and normalize-space()='Создать']");

private final SelenideElement toggleModal =
    $x("//div[contains(@class, 'Modal-root') and .//h6[normalize-space()='Создание тогла']]");

private final SelenideElement nameInputInModal =
    $x("//div[contains(@class, 'Modal-root') and .//h6[normalize-space()='Создание тогла']]//input[@name='name']");

// ❌ Плохие локаторы (хрупкие)
private final SelenideElement createButton = $(".css-1234567");
private final SelenideElement modal = $x("//div[1]/div[2]/div[3]");
```

### 2. Работа с динамическим контентом

Для элементов с динамическим текстом используйте параметризованные методы:

```java
// Метод для поиска карточки тогла по имени
private SelenideElement toggleCard(String toggleName) {
    return $x("//h6[normalize-space()=" + xpathLiteral(toggleName) + "]"
            + "/ancestor::div[contains(@class, 'MuiBox-root')]");
}

// Использование
public FeatureToggleManagementPage shouldHaveToggle(String toggleName) {
    shouldBeVisible(toggleCard(toggleName));
    return this;
}
```

### 3. Контекстные локаторы

Для элементов внутри определенных контейнеров:

```java
// Базовый контейнер
private SelenideElement createToggleModal() {
    return $x("//div[contains(@class, 'Modal-root') and .//h6[normalize-space()='Создание тогла']]");
}

// Элементы внутри контейнера
private final SelenideElement nameInputInModal =
    createToggleModal().$x(".//input[@name='name']");

// Или через один XPath
private final SelenideElement nameInputInModal =
    $x("//div[contains(@class, 'Modal-root') and .//h6[normalize-space()='Создание тогла']]//input[@name='name']");
```

## Методы страниц

### 1. Методы навигации

Все методы навигации должны возвращать соответствующую страницу:

```java
@Step("Открыть страницу создания тогла")
public CreateTogglePage clickCreate() {
    createButton.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
                .shouldBe(Condition.enabled, DEFAULT_TIMEOUT)
                .click();
    return PageFactory.get(CreateTogglePage.class);
}

@Step("Отменить создание тогла")
public FeatureToggleManagementPage cancel() {
    clickWhenEnabled(cancelButton);
    return PageFactory.get(FeatureToggleManagementPage.class);
}
```

### 2. Методы заполнения форм

Все методы заполнения должны возвращать `this` для поддержки Fluent API:

```java
@Step("Заполнить название тогла: {name}")
public CreateTogglePage fillName(String name) {
    nameInput.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
             .shouldBe(Condition.enabled, DEFAULT_TIMEOUT)
             .clear();
    nameInput.setValue(name);
    return this;
}

@Step("Заполнить описание тогла")
public CreateTogglePage fillDescription(String description) {
    descriptionInput.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
                    .shouldBe(Condition.enabled, DEFAULT_TIMEOUT)
                    .clear();
    descriptionInput.setValue(description);
    return this;
}
```

### 3. Методы проверок

Все проверки должны начинаться с `should`:

```java
@Step("Проверить, что страница создания тогла открыта")
public CreateTogglePage shouldBeOpened() {
    shouldBeVisible(modalTitle);
    shouldBeVisible(nameInput);
    return this;
}

@Step("Проверить, что элементы формы доступны")
public CreateTogglePage shouldHaveAvailableControls() {
    nameInput.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
             .shouldBe(Condition.enabled, DEFAULT_TIMEOUT);
    submitButton.shouldBe(Condition.visible, DEFAULT_TIMEOUT);
    return this;
}

@Step("Проверить, что кнопка отправки заблокирована")
public CreateTogglePage shouldHaveDisabledSubmitButton() {
    submitButton.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
                .shouldBe(Condition.disabled, DEFAULT_TIMEOUT);
    return this;
}
```

### 4. Работа с переключателями и чекбоксами

```java
@Step("Включить тогл")
public CreateTogglePage enableToggle() {
    if (!toggleCheckbox.is(Condition.checked)) {
        toggleSwitch.click();
    }
    toggleCheckbox.shouldBe(Condition.checked, DEFAULT_TIMEOUT);
    return this;
}

@Step("Выключить тогл")
public CreateTogglePage disableToggle() {
    if (toggleCheckbox.is(Condition.checked)) {
        toggleSwitch.click();
    }
    toggleCheckbox.shouldNotBe(Condition.checked, DEFAULT_TIMEOUT);
    return this;
}
```

## Компоненты UI

Для переиспользуемых элементов интерфейса создавайте отдельные компоненты:

```java
public class ToggleCardComponent extends BasePage {
    private final String toggleName;
    
    public ToggleCardComponent(String toggleName) {
        this.toggleName = toggleName;
    }
    
    @Step("Проверить видимость карточки тогла: {this.toggleName}")
    public ToggleCardComponent shouldBeVisible() {
        shouldBeVisible(card());
        return this;
    }
    
    @Step("Проверить название тогла: {this.toggleName}")
    public ToggleCardComponent shouldHaveTitle() {
        title().shouldBe(Condition.visible, DEFAULT_TIMEOUT)
               .shouldHave(Condition.exactText(toggleName));
        return this;
    }
    
    @Step("Проверить статус Активен: {this.toggleName}")
    public ToggleCardComponent shouldBeActive() {
        status("Активен").shouldBe(Condition.visible, DEFAULT_TIMEOUT);
        return this;
    }
    
    // Приватные методы для локаторов
    private SelenideElement card() {
        return $x("//h6[normalize-space()=" + xpathLiteral(toggleName) + "]"
                + "/ancestor::div[contains(@class, 'MuiBox-root')]");
    }
    
    private SelenideElement title() {
        return $x("//h6[normalize-space()=" + xpathLiteral(toggleName) + "]");
    }
    
    private SelenideElement status(String statusText) {
        return card().$x(".//p[normalize-space()=" + xpathLiteral(statusText) + "]");
    }
}
```

## PageFactory - Фабрика страниц

Используйте `PageFactory` для создания экземпляров страниц:

```java
public class PageFactory {
    private PageFactory() {
        // Утилитный класс
    }
    
    public static <T> T get(Class<T> pageClass) {
        return page(pageClass);
    }
}

// Использование в тестах и страницах
FeatureToggleManagementPage mainPage = PageFactory.get(FeatureToggleManagementPage.class);
CreateTogglePage createPage = PageFactory.get(CreateTogglePage.class);
```

## Работа с датами в UI

### Заполнение полей типа date

```java
private static final DateTimeFormatter DATE_INPUT_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE;

@Step("Заполнить дату начала: {startDate}")
public CreateTogglePage fillStartDate(LocalDate startDate) {
    setDate(startDateInput, startDate);
    return this;
}

private void setDate(SelenideElement dateInput, LocalDate date) {
    String dateValue = date.format(DATE_INPUT_FORMATTER);
    dateInput.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
             .shouldBe(Condition.enabled, DEFAULT_TIMEOUT);
    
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

### Проверка отображения дат

```java
private static final DateTimeFormatter DISPLAY_DATE_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy 00:00");

@Step("Проверить дату начала: {startDate}")
public ToggleCardComponent shouldHaveStartDate(LocalDate startDate) {
    String expectedDate = startDate.format(DISPLAY_DATE_FORMATTER);
    startDateElement().shouldHave(Condition.text(expectedDate), DEFAULT_TIMEOUT);
    return this;
}
```

## Обработка ошибок и валидации

```java
@Step("Проверить ошибку валидации имени")
public CreateTogglePage shouldHaveNameValidationError() {
    nameValidationError.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
                      .shouldHave(Condition.text("доступны только латиница и символ"));
    return this;
}

@Step("Проверить ошибку валидации дат")
public CreateTogglePage shouldHaveDateValidationError() {
    dateValidationError.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
                      .shouldHave(Condition.text("дата начала действия должна быть раньше"));
    return this;
}
```

## Ожидания и таймауты

Всегда используйте явные ожидания:

```java
// ✅ Правильно - с явным ожиданием
element.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
       .shouldBe(Condition.enabled, DEFAULT_TIMEOUT)
       .click();

// ❌ Неправильно - без ожиданий
element.click();
```

## Соглашения об именовании

### Имена классов страниц
- `{НазваниеСтраницы}Page` - например, `CreateTogglePage`, `FeatureToggleManagementPage`

### Имена компонентов
- `{НазваниеКомпонента}Component` - например, `ToggleCardComponent`, `FilterComponent`

### Имена методов
- Навигация: `open*()`, `click*()`, `go*()`, `navigate*()`
- Заполнение: `fill*()`, `enter*()`, `type*()`, `set*()`
- Действия: `enable*()`, `disable*()`, `select*()`, `submit*()`, `cancel*()`
- Проверки: `should*()`, `verify*()`

### Имена элементов
- `{назначение}{Тип}` - например, `nameInput`, `submitButton`, `errorMessage`

## Лучшие практики

1. **Один класс - одна страница** или логически связанная группа элементов
2. **Fluent API** - все методы возвращают либо `this`, либо следующую страницу
3. **Инкапсуляция локаторов** - все SelenideElement поля должны быть private
4. **Аннотации @Step** - для каждого публичного метода
5. **Использование констант** - для путей, форматтеров, повторяющихся значений
6. **Безопасные клики** - всегда проверяйте состояние элемента перед взаимодействием
7. **Контекстные локаторы** - используйте область видимости для поиска элементов
8. **Переиспользование** - выносите общую логику в компоненты
9. **Читаемость** - методы должны читаться как естественный язык
10. **Стабильность** - используйте устойчивые к изменениям локаторы

## Пример полного Page Object класса

```java
public class CreateTogglePage extends BasePage {
    private static final DateTimeFormatter DATE_INPUT_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE;

    private final SelenideElement modal =
            $x("//div[contains(@class, 'Modal-root') and .//h6[normalize-space()='Создание тогла']]");
    private final SelenideElement title =
            $x("//div[contains(@class, 'Modal-root')]//h6[normalize-space()='Создание тогла']");
    private final SelenideElement nameInput =
            $x("//div[contains(@class, 'Modal-root')]//input[@name='name']");
    private final SelenideElement submitButton =
            $x("//div[contains(@class, 'Modal-root')]//button[@type='submit']");

    @Step("Проверить открытие формы создания")
    public CreateTogglePage shouldBeOpened() {
        shouldBeVisible(modal);
        shouldBeVisible(title);
        return this;
    }

    @Step("Заполнить название: {name}")
    public CreateTogglePage fillName(String name) {
        nameInput.shouldBe(Condition.visible, DEFAULT_TIMEOUT)
                 .shouldBe(Condition.enabled, DEFAULT_TIMEOUT)
                 .clear()
                 .setValue(name);
        return this;
    }

    @Step("Отправить форму")
    public FeatureToggleManagementPage submit() {
        clickWhenEnabled(submitButton);
        return PageFactory.get(FeatureToggleManagementPage.class);
    }
}
```