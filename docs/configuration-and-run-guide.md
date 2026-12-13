# Конфигурация и запуск тестов - Руководство

## Конфигурация окружений

Проект поддерживает несколько окружений через профили Spring:

### Файлы конфигурации

```
src/test/resources/
├── application-development.properties    # Тестовое окружение (по умолчанию)
├── application-preproduction.properties  # Предпродовое окружение
└── bootstrap.yml                        # Конфигурация Spring Cloud (если есть)
```

### Структура конфигурации

```properties
# URL сервисов
feature_url=https://apl-test.alfastrah.ru/
feature_inner_url=https://apl-test.alfastrah.ru/
feature_ui_url=https://ap-test.alfastrah.ru

# Keycloak настройки
keycloak_url=https://keycloak-test.alfastrah.ru/realms/sso/protocol/openid-connect/token
client_id=shell-team
grant_type=password

# UI тесты - браузер
remote_url=http://localhost:4444/wd/hub
browser=chrome
browser_version=latest
browser_size=1920x1080
timeout=17000
headless=false
selenoid.enable_vnc=true
selenoid.enable_log=true
selenoid.enable_video=false

# База данных
db.jdbc_url=jdbc:postgresql://shell-test-db.vesta.ru:5432/agent-platform
db.schema=feature
db.pool.maxSize=2

# Секреты из Vault
keycloak.username=${KEYCLOAK_USERNAME}
keycloak.password=${KEYCLOAK_PASSWORD}
client_secret=${KEYCLOAK_SHELL_TEAM_SECRET}
db.username=${DB_USERNAME}
db.password=${PG_PASSWORD}
```

## Maven профили

### Профиль parallel-api

Запускает только API тесты с тегом `@API`:

```xml
<profile>
    <id>parallel-api</id>
    <properties>
        <tagExpression>API</tagExpression>
    </properties>
    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-surefire-plugin</artifactId>
                <configuration>
                    <systemPropertyVariables>
                        <junit.jupiter.execution.parallel.enabled>false</junit.jupiter.execution.parallel.enabled>
                    </systemPropertyVariables>
                </configuration>
            </plugin>
        </plugins>
    </build>
</profile>
```

### Профиль parallel-ui

Запускает только UI тесты с тегом `@UI` с поддержкой параллельного выполнения:

```xml
<profile>
    <id>parallel-ui</id>
    <properties>
        <tagExpression>UI</tagExpression>
    </properties>
    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-surefire-plugin</artifactId>
                <configuration>
                    <systemPropertyVariables>
                        <junit.jupiter.execution.parallel.enabled>true</junit.jupiter.execution.parallel.enabled>
                        <junit.jupiter.execution.parallel.mode.default>concurrent</junit.jupiter.execution.parallel.mode.default>
                        <junit.jupiter.execution.parallel.mode.classes.default>concurrent</junit.jupiter.execution.parallel.mode.classes.default>
                        <junit.jupiter.execution.parallel.config.strategy>fixed</junit.jupiter.execution.parallel.config.strategy>
                        <junit.jupiter.execution.parallel.config.fixed.parallelism>3</junit.jupiter.execution.parallel.config.fixed.parallelism>
                    </systemPropertyVariables>
                </configuration>
            </plugin>
        </plugins>
    </build>
</profile>
```

## Способы запуска тестов

### 1. Через Maven

```bash
# Все тесты
mvn test

# Только API тесты
mvn test -Pparallel-api

# Только UI тесты  
mvn test -Pparallel-ui

# С конкретным окружением
mvn test -Denv=preproduction

# Конкретный тестовый класс
mvn test -Dtest=SavingToggleTests

# Конкретный тестовый метод
mvn test -Dtest=SavingToggleTests#saveToggleWithRequiredFields

# С дополнительными параметрами
mvn test -Dtest=FeatureToggleCreationUiTests -Denv=development -Dbrowser=chrome

# Только SMOKE тесты
mvn test -Dgroups=SMOKE

# Исключить определенные теги
mvn test -DexcludedGroups=SMOKE
```

### 2. Через IDE

В IntelliJ IDEA или Eclipse:

1. Правый клик на тестовом классе или методе
2. "Run" или "Debug"
3. Настройка VM options: `-Denv=development -Dbrowser=chrome`

### 3. Через GitLab CI

```yaml
# Пример из .gitlab-ci.yml
test:api:
  stage: test
  script:
    - mvn test -Pparallel-api -Denv=development
  artifacts:
    reports:
      junit: target/surefire-reports/*.xml
    paths:
      - target/allure-results/

test:ui:
  stage: test  
  script:
    - mvn test -Pparallel-ui -Denv=development -Dbrowser=chrome
  artifacts:
    reports:
      junit: target/surefire-reports/*.xml
    paths:
      - target/allure-results/
```

## Системные свойства

### Окружение

```bash
-Denv=development          # development (по умолчанию), preproduction
```

### Браузер (для UI тестов)

```bash
-Dbrowser=chrome           # chrome (по умолчанию), firefox, edge, safari
-Dbrowser_version=latest   # Версия браузера: latest или previous
-Dbrowser_size=1920x1080   # Размер окна браузера
-Dheadless=true           # Запуск в headless режиме
-Dremote_url=http://localhost:4444/wd/hub  # URL Selenoid
```

### Таймауты

```bash
-Dtimeout=20000           # Таймаут ожидания элементов (мс)
```

### Параллельное выполнение

```bash
-Djunit.jupiter.execution.parallel.enabled=true
-Djunit.jupiter.execution.parallel.config.fixed.parallelism=5
```

### Allure отчеты

```bash
-Dallure.results.directory=target/allure-results
```

## Переменные окружения

Для локального запуска установите переменные окружения или используйте .env файл:

```bash
# Keycloak
export KEYCLOAK_USERNAME="test_user"
export KEYCLOAK_PASSWORD="test_password"  
export KEYCLOAK_SHELL_TEAM_SECRET="secret_key"
export KEYCLOAK_INNER_SHELL_TEAM_SECRET="inner_secret_key"

# База данных
export DB_USERNAME="test_db_user"
export PG_PASSWORD="test_db_password"
```

### Для Windows (PowerShell)

```powershell
$env:KEYCLOAK_USERNAME="test_user"
$env:KEYCLOAK_PASSWORD="test_password"
$env:KEYCLOAK_SHELL_TEAM_SECRET="secret_key"
$env:KEYCLOAK_INNER_SHELL_TEAM_SECRET="inner_secret_key"
$env:DB_USERNAME="test_db_user"
$env:PG_PASSWORD="test_db_password"
```

### Для Windows (CMD)

```cmd
set KEYCLOAK_USERNAME=test_user
set KEYCLOAK_PASSWORD=test_password
set KEYCLOAK_SHELL_TEAM_SECRET=secret_key
set KEYCLOAK_INNER_SHELL_TEAM_SECRET=inner_secret_key
set DB_USERNAME=test_db_user
set PG_PASSWORD=test_db_password
```

## Генерация Allure отчетов

### Локально

```bash
# Запуск тестов с генерацией результатов
mvn test

# Генерация HTML отчета и автоматическое открытие в браузере
mvn allure:serve

# Или генерация статического отчета
mvn allure:report
# Отчет будет в target/site/allure-maven-plugin/
```

### В CI/CD

```yaml
# Генерация отчета в пайплайне
generate-report:
  stage: report
  script:
    - mvn allure:report
  artifacts:
    paths:
      - target/site/allure-maven-plugin/
  only:
    - main
    - develop
```

## Конфигурация браузера

### Поддерживаемые браузеры

- `chrome` - Google Chrome (по умолчанию)
- `firefox` - Mozilla Firefox  
- `edge` - Microsoft Edge
- `safari` - Safari (только на macOS)
- `opera` - Opera
- `chrome-for-testing` - Chrome for Testing

### Selenoid конфигурация

Проект настроен для работы с локальным Selenoid:

```java
// В BaseConfiguration
MutableCapabilities capabilities = new MutableCapabilities();
capabilities.setCapability("enableVNC", true);
capabilities.setCapability("enableLog", true);
capabilities.setCapability("enableVideo", false);
capabilities.setCapability("screenResolution", Configuration.browserSize + "x24");
Configuration.browserCapabilities = capabilities;
```

### Локальный запуск браузера

Для локального запуска без Selenoid:

```bash
mvn test -Pparallel-ui -Dremote_url=""
```

## База данных

### Подключение

Проект использует HikariCP для пула соединений:

```java
// Конфигурация в DbManager
HikariConfig config = new HikariConfig();
config.setJdbcUrl(ConfigService.get("db.jdbc_url"));
config.setUsername(ConfigService.get("db.username"));
config.setPassword(ConfigService.get("db.password"));
config.setSchema(ConfigService.get("db.schema"));
config.setMaximumPoolSize(Integer.parseInt(ConfigService.get("db.pool.maxSize")));
```

### Очистка данных

Автоматическая очистка настроена через `@AfterEach`:

```java
@AfterEach
void cleanupCreatedToggles() {
    if (!DbManager.isInitialized()) {
        return;
    }
    
    try {
        FeatureToggleCleanupHelper.cleanupFeatureTogglesForTestUser();
    } catch (Exception e) {
        System.err.println("Cleanup failed: " + e.getMessage());
    }
}
```

## Spring конфигурация

### Bootstrap конфигурация

Если используется Spring Cloud Config:

```yaml
# bootstrap.yml
spring:
  application:
    name: feature-autotests
  cloud:
    config:
      uri: ${CONFIG_SERVER_URI:http://config-server:8888}
      profile: ${spring.profiles.active:development}
```

### Профили активации

```bash
# Активация профиля через системное свойство
-Dspring.profiles.active=development

# Или через переменную окружения  
export SPRING_PROFILES_ACTIVE=development
```

## Отладка

### Логирование

```properties
# В application-{env}.properties для увеличения детализации логов
logging.level.ru.alfastrah.agentplatform=DEBUG
logging.level.org.springframework.web=DEBUG
logging.level.io.restassured=DEBUG
```

### Debugging тестов

```bash
# Запуск с возможностью подключения отладчика
mvn test -Dmaven.surefire.debug="-Xdebug -Xrunjdwp:transport=dt_socket,server=y,suspend=y,address=5005"
```

### Selenide debugging

```bash
# Включение скриншотов и сохранения HTML на каждом шаге
-Dselenide.screenshots=true
-Dselenide.savePageSource=true

# Подробные логи Selenide
-Dselenide.reports=target/selenide-reports
```

## Troubleshooting

### Частые проблемы

#### 1. Браузер не запускается

```bash
# Проверьте доступность Selenoid
curl -I http://localhost:4444/status

# Запустите локально без remote_url
mvn test -Pparallel-ui -Dremote_url=""
```

#### 2. Проблемы с авторизацией

```bash
# Проверьте переменные окружения
echo $KEYCLOAK_USERNAME
echo $KEYCLOAK_PASSWORD

# Проверьте доступность Keycloak
curl -I https://keycloak-test.alfastrah.ru/realms/sso/protocol/openid-connect/token
```

#### 3. Проблемы с БД

```bash
# Проверьте подключение к БД
psql -h shell-test-db.vesta.ru -p 5432 -U $DB_USERNAME -d agent-platform

# Проверьте схему
\dt feature.*
```

#### 4. Тесты падают с timeout

```bash
# Увеличьте таймаут
mvn test -Dtimeout=30000

# Или отключите headless режим для просмотра
mvn test -Pparallel-ui -Dheadless=false
```

### Полезные команды

```bash
# Очистка target директории
mvn clean

# Пропуск тестов при сборке
mvn install -DskipTests

# Запуск только конкретного теста с полным логированием
mvn test -Dtest=SavingToggleTests#saveToggleWithRequiredFields -X

# Получение помощи по доступным профилям
mvn help:all-profiles

# Просмотр эффективного POM с учетом профилей
mvn help:effective-pom -Pparallel-ui
```

## Пример полного запуска

### Локальная разработка

```bash
# 1. Установить переменные окружения
export KEYCLOAK_USERNAME="your_username"
export KEYCLOAK_PASSWORD="your_password"  
export KEYCLOAK_SHELL_TEAM_SECRET="your_secret"
export KEYCLOAK_INNER_SHELL_TEAM_SECRET="your_inner_secret"
export DB_USERNAME="your_db_user"
export PG_PASSWORD="your_db_password"

# 2. Запустить все тесты
mvn clean test

# 3. Сгенерировать отчет
mvn allure:serve
```

### CI/CD пайплайн

```bash
# 1. API тесты
mvn clean test -Pparallel-api -Denv=development

# 2. UI тесты  
mvn test -Pparallel-ui -Denv=development -Dbrowser=chrome -Dheadless=true

# 3. Генерация отчета
mvn allure:report
```

### Отладка конкретного теста

```bash
# UI тест с видимым браузером и увеличенным таймаутом
mvn test -Dtest=FeatureToggleCreationUiTests#shouldCreateEnabledToggleWithoutDates \
         -Denv=development \
         -Dbrowser=chrome \
         -Dheadless=false \
         -Dtimeout=30000 \
         -Dremote_url=""

# API тест с подробным логированием
mvn test -Dtest=SavingToggleTests#saveToggleWithRequiredFields \
         -Denv=development \
         -X
```
