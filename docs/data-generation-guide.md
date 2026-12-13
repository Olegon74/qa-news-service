# Генерация тестовых данных - Руководство

## Общие принципы

Все тестовые данные в проекте генерируются автоматически с помощью JavaFaker и кастомных генераторов. Это обеспечивает:

1. **Уникальность данных** - каждый тест использует уникальные значения
2. **Изоляцию тестов** - тесты не влияют друг на друга
3. **Читаемость** - генерируемые данные имеют понятную структуру
4. **Валидность** - данные соответствуют бизнес-правилам

## ToggleDataGenerator - Основной генератор

### Генерация имен тогглов

```java
// Основной метод - генерирует имена вида TEST_ABCDEFGHIJKL
public static String generateName() {
    return "TEST_" + FAKER.regexify("[A-Z]{12}");
}

// Для негативных тестов - имена в нижнем регистре
public static String generateLowerCaseName() {
    return "test_" + FAKER.regexify("[a-z]{8}");
}

// Для негативных тестов - имена на кириллице
public static String generateCyrillicName() {
    return ("тест_" + FAKER.regexify("[а-я]{6}")).toUpperCase(new Locale("ru"));
}

// Генерация имени конкретной длины
public static String generateName(int length) {
    String prefix = "TEST_";
    if (length <= prefix.length()) {
        return repeat("A", length);
    }
    return prefix + FAKER.regexify("[A-Z]{" + (length - prefix.length()) + "}");
}
```

### Генерация описаний

```java
// Стандартное описание длиной 10-40 символов
public static String generateDescription() {
    return FAKER.lorem().characters(10, 40)
            .replaceAll("[^a-zA-Zа-яА-ЯЁё0-9 \\-:=,.]", "A");
}

// Описание конкретной длины
public static String generateDescription(int length) {
    return repeat("A", length);
}

// Описание с кириллическим текстом и уникальным суффиксом
public static String generateCyrillicDescription(String baseText) {
    return baseText + " " + FAKER.number().digits(4);
}
```

### Генерация дат

```java
// Дата начала действия тогла (завтра от текущей даты)
public static String generatePeriodStartValid() {
    return ZonedDateTime.now(MOSCOW_ZONE).plusDays(1).format(FORMATTER);
}

// Дата окончания действия (через 5-10 дней)
public static String generatePeriodEndValid() {
    int daysToAdd = FAKER.number().numberBetween(5, 11);
    return ZonedDateTime.now(MOSCOW_ZONE).plusDays(daysToAdd).format(FORMATTER);
}

// Дата на конкретное количество дней от текущей
public static String generatePeriodDateAtStartOfDay(int daysToAdd) {
    return LocalDate.now(MOSCOW_ZONE)
            .plusDays(daysToAdd)
            .atStartOfDay(MOSCOW_ZONE)
            .format(FORMATTER);
}

// Неправильный формат дат для негативных тестов
public static String generatePeriodStartSlashFormatted() {
    return ZonedDateTime.now(MOSCOW_ZONE).plusDays(1).format(SLASH_FORMATTER);
}
```

### Генерация невалидных данных

```java
// Невалидное значение для поля enabled
public static String generateInvalidEnabledValue() {
    return "Test" + FAKER.number().digits(3);
}
```

## Использование в UI тестах

### В BaseUiTest

```java
@BeforeEach
@Step("Подготовить UI-тест")
protected void prepareUiTest() {
    // Генерация уникальных данных для каждого теста
    toggleName = ToggleDataGenerator.generateName();
    description = ToggleDataGenerator.generateDescription();
}

protected static LocalDate validStartDate() {
    return LocalDate.now(MOSCOW_ZONE).plusDays(1);
}

protected LocalDate validEndDate() {
    return LocalDate.now(MOSCOW_ZONE).plusDays(3);
}
```

### В UI тестах

```java
@Test
void shouldCreateToggleWithDates() {
    LocalDate startDate = validStartDate();
    LocalDate endDate = validEndDate();
    
    featureToggleManagementPage.openPage()
            .clickCreate()
            .fillName(toggleName)           // Сгенерированное имя
            .fillDescription(description)   // Сгенерированное описание
            .fillStartDate(startDate)       // Вычисленная дата
            .fillEndDate(endDate)           // Вычисленная дата
            .submit();
}

@Test  
void shouldValidateInvalidName() {
    featureToggleManagementPage.openPage()
            .clickCreate()
            .fillName(INVALID_CYRILLIC_NAME)  // Константа из BaseUiTest
            .shouldHaveValidationError();
}
```

## Использование в API тестах

### В RequestBuilder классах

```java
public class ToggleRequestBuilder {
    
    public static ToggleModel buildRequiredToggleRequest() {
        return ToggleModel.builder()
                .name(ToggleDataGenerator.generateName())                    // Уникальное имя
                .description(ToggleDataGenerator.generateDescription())      // Уникальное описание
                .enabled(false)
                .build();
    }
    
    public static ToggleModel buildDefaultToggleRequest() {
        return ToggleModel.builder()
                .name(ToggleDataGenerator.generateName())
                .description(ToggleDataGenerator.generateDescription()) 
                .enabled(false)
                .period(PeriodModel.builder()
                        .start(ToggleDataGenerator.generatePeriodStartValid())  // Валидная дата начала
                        .end(ToggleDataGenerator.generatePeriodEndValid())      // Валидная дата окончания
                        .build())
                .build();
    }
}
```

### В параметризованных тестах

```java
static Stream<Arguments> invalidNameProvider() {
    return Stream.of(
        arguments(null, List.of("не должно равняться null")),
        arguments("", List.of("размер должен находиться в диапазоне от 1 до 100")),
        arguments(ToggleDataGenerator.generateName(101), List.of("размер должен находиться в диапазоне от 1 до 100")),
        arguments(ToggleDataGenerator.generateCyrillicName(), List.of("доступны только латиница и символ подчеркивания")),
        arguments(ToggleDataGenerator.generateLowerCaseName(), List.of("доступны только латиница в верхнем регистре"))
    );
}

static Stream<Arguments> invalidDescriptionProvider() {
    return Stream.of(
        arguments(null, List.of("не должно равняться null")),
        arguments("", List.of("размер должен находиться в диапазоне от 1 до 200")),
        arguments(ToggleDataGenerator.generateDescription(201), List.of("размер должен находиться в диапазоне от 1 до 200"))
    );
}
```

## Работа с датами и временными зонами

### Московская временная зона

Все операции с датами используют московскую временную зону:

```java
protected static final ZoneId MOSCOW_ZONE = ZoneId.of("Europe/Moscow");

// Для UI тестов
protected static LocalDate validStartDate() {
    return LocalDate.now(MOSCOW_ZONE).plusDays(1);
}

// Для API тестов
public static String generatePeriodStartValid() {
    return ZonedDateTime.now(MOSCOW_ZONE).plusDays(1).format(FORMATTER);
}
```

### Форматы дат

```java
// Для API (ISO формат с временем)
private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

// Для UI полей типа date
private static final DateTimeFormatter DATE_INPUT_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE;

// Для отображения в UI компонентах
private static final DateTimeFormatter DISPLAY_DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy 00:00");

// Неправильный формат для негативных тестов
private static final DateTimeFormatter SLASH_FORMATTER = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss");
```

## Константы для негативного тестирования

### В BaseUiTest

```java
protected static final String INVALID_CYRILLIC_NAME = ToggleDataGenerator.generateCyrillicName();
```

### В тестовых провайдерах

```java
// Граничные значения
public static final int MIN_NAME_LENGTH = 1;
public static final int MAX_NAME_LENGTH = 100;
public static final int MIN_DESCRIPTION_LENGTH = 1;
public static final int MAX_DESCRIPTION_LENGTH = 200;

// Тестовые данные на границах
arguments(ToggleDataGenerator.generateName(MAX_NAME_LENGTH + 1), List.of("превышен максимальный размер")),
arguments(ToggleDataGenerator.generateDescription(MAX_DESCRIPTION_LENGTH + 1), List.of("превышен максимальный размер"))
```

## Генерация сложных объектов

### Для raw body в негативных тестах

```java
// В BaseApiTest
protected Map<String, Object> buildToggleBody(String name, String description, Object enabled, String start, String end) {
    Map<String, Object> period = new LinkedHashMap<>();
    period.put("start", start);
    period.put("end", end);

    Map<String, Object> body = new LinkedHashMap<>();
    body.put("name", name);
    body.put("description", description); 
    body.put("enabled", enabled);
    body.put("period", period);
    return body;
}

// Использование
var invalidRequest = buildToggleBody(
    ToggleDataGenerator.generateName(),
    ToggleDataGenerator.generateDescription(),
    ToggleDataGenerator.generateInvalidEnabledValue(), // Невалидный enabled
    null,
    null
);
```

## DataGenerator - Базовый генератор

Общий генератор для других типов данных:

```java
public class DataGenerator {
    private static final Faker FAKER = new Faker(new Locale("ru"));
    
    public static String generateEmail() {
        return FAKER.internet().emailAddress();
    }
    
    public static String generatePhoneNumber() {
        return FAKER.phoneNumber().phoneNumber();
    }
    
    public static int generateRandomInt(int min, int max) {
        return FAKER.number().numberBetween(min, max);
    }
    
    public static String generateUuid() {
        return UUID.randomUUID().toString();
    }
}
```

## Лучшие практики

### 1. Уникальность данных

```java
// ✅ Правильно - каждый вызов генерирует уникальные данные
String name1 = ToggleDataGenerator.generateName(); // TEST_ABCDEFGHIJKL
String name2 = ToggleDataGenerator.generateName(); // TEST_MNOPQRSTUVWX

// ❌ Неправильно - хардкод значений
String name = "TEST_TOGGLE_123";
```

### 2. Использование констант для невалидных данных

```java
// ✅ Правильно - константа в базовом классе
protected static final String INVALID_CYRILLIC_NAME = ToggleDataGenerator.generateCyrillicName();

// ❌ Неправильно - генерация в каждом тесте  
String invalidName = ToggleDataGenerator.generateCyrillicName(); // Может отличаться
```

### 3. Соответствие бизнес-правилам

```java
// ✅ Правильно - имя соответствует формату API
public static String generateName() {
    return "TEST_" + FAKER.regexify("[A-Z]{12}"); // Только заглавные латинские + подчеркивание
}

// ❌ Неправильно - может содержать недопустимые символы
public static String generateName() {
    return FAKER.lorem().word(); // Может быть на любом языке
}
```

### 4. Читаемость генерируемых данных

```java
// ✅ Правильно - понятный префиксы
"TEST_ABCDEFGHIJKL"           // Сразу видно, что это тестовый тоггл
"Описание для теста 1234"     // Понятное описание

// ❌ Неправильно - непонятные данные
"AsD3#$fG"                    // Не понятно, что это такое
"lorem ipsum dolor"           // Не связано с доменом
```

### 5. Временные зоны

```java
// ✅ Правильно - используйте московскую зону везде
LocalDate.now(MOSCOW_ZONE).plusDays(1)

// ❌ Неправильно - системная временная зона может отличаться
LocalDate.now().plusDays(1)
```

### 6. Форматы дат

```java
// ✅ Правильно - используйте правильный формат для каждого случая
String apiDate = date.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"));     // Для API
String uiDate = date.format(DateTimeFormatter.ISO_LOCAL_DATE);                          // Для UI полей

// ❌ Неправильно - один формат для всех случаев
String date = date.toString(); // Может не подойти для API/UI
```

## Шаблоны использования

### Новый UI тест

```java
@Test
void shouldCreateNewFeature() {
    // Данные генерируются автоматически в prepareUiTest()
    LocalDate startDate = validStartDate();
    LocalDate endDate = validEndDate();
    
    somePage.openPage()
            .fillName(toggleName)        // Уникальное имя
            .fillDescription(description) // Уникальное описание  
            .fillDates(startDate, endDate)
            .submit();
}
```

### Новый API тест

```java
@Test  
void shouldCreateNewFeature() {
    // Arrange
    ToggleModel request = ToggleRequestBuilder.buildRequiredToggleRequest();
    
    // Act
    ToggleResponse response = client.create(request)
            .should(hasStatusCode(201))
            .as(ToggleResponse.class);
            
    // Assert - проверяем, что данные совпадают с запросом
    assertThat(response.getName(), equalTo(request.getName()));
}
```

### Параметризованный тест

```java
@ParameterizedTest
@MethodSource("invalidNamesProvider")
void shouldRejectInvalidNames(String invalidName, List<String> expectedErrors) {
    ToggleModel request = ToggleRequestBuilder.buildRequiredToggleRequest();
    request.setName(invalidName); // Используем параметр
    
    ErrorResponse error = client.create(request)
            .should(hasStatusCode(400))
            .as(ErrorResponse.class);
            
    assertErrorsMatch(error, expectedErrors);
}

static Stream<Arguments> invalidNamesProvider() {
    return Stream.of(
        arguments(ToggleDataGenerator.generateCyrillicName(), List.of("только латиница")),
        arguments(ToggleDataGenerator.generateName(101), List.of("превышена длина"))
    );
}