# Руководство по Prometheus и Grafana в QA News Service

Prometheus собирает и хранит метрики backend. В его интерфейсе можно проверить, доступен ли Actuator, и выполнить запрос PromQL. Grafana использует этот же Prometheus для графиков. Разбор конфигурации и Java-кода — в [документе по реализации](implementation.md).

## 1. Подготовить окружение

Запусти Docker Desktop в режиме Linux containers. Открой PowerShell в корне `qa-news-service`, где лежит [`docker-compose.yml`](../../docker-compose.yml). Если файл `.env` ещё не создан, скопируй шаблон:

```powershell
if (-not (Test-Path .env)) {
    Copy-Item .env.example .env
}
```

В локальном `.env` установи следующие значения. Вместо `<свой-пароль>` задай собственный пароль Grafana.

```dotenv
SPRING_PROFILES_ACTIVE=monitoring
FRONTEND_PORT=3001
GRAFANA_ADMIN_PASSWORD='<свой-пароль>'
```

- `SPRING_PROFILES_ACTIVE` запускает management-сервер внутри Spring Boot.
- `FRONTEND_PORT` оставляет `3000` для Grafana и публикует frontend на `3001`.
- `GRAFANA_ADMIN_PASSWORD` используется при создании начальной учётной записи в Grafana. Локальный `.env` исключён из Git.

Если frontend уже запущен на `3000`, запускай весь Compose-проект с новой настройкой, как показано ниже. Compose пересоздаст frontend с портом `3001`.

## 2. Запустить и проверить контейнеры

Проверь, что Compose видит профиль `monitoring`, и выполни первый запуск с пересборкой backend:

```powershell
docker compose config --profiles
docker compose --profile monitoring up -d --build
docker compose --profile monitoring ps
```

Профиль поднимает `prometheus` и `grafana` вместе с основными сервисами `postgres`, `kafka`, `backend` и `frontend`. Ключ `--build` нужен при первом запуске после добавления мониторинга и после изменений кода или конфигурации Spring, которая входит в образ.

Для обычного повторного запуска:

```powershell
docker compose --profile monitoring up -d
```

Чтобы наблюдать за запуском мониторинга:

```powershell
docker compose --profile monitoring logs -f prometheus grafana
```

`Ctrl+C` завершает просмотр логов. Контейнеры продолжают работать, так как были запущены с `-d`. Пока backend загружается, Prometheus может показывать `DOWN`. После старта Spring и очередного опроса цель должна перейти в `UP`.

## 3. Адреса и учётные данные

| Что открыть | Адрес | Как войти |
| --- | --- | --- |
| Grafana | [http://127.0.0.1:3000](http://127.0.0.1:3000) | Логин `admin`. На первом запуске пароль берётся из `GRAFANA_ADMIN_PASSWORD` в корневом `.env`. |
| Дашборд QA News Service | [QA News Service — Application Monitoring](http://127.0.0.1:3000/d/qa-news-application/qa-news-service-application-monitoring) | Та же учётная запись Grafana. |
| Prometheus | [http://127.0.0.1:9090/query](http://127.0.0.1:9090/query) | Открывается с локальной машины без логина и пароля. |
| Статус сбора | [Prometheus Targets](http://127.0.0.1:9090/targets) | В строке `qa-news-service` ищи `UP` и адрес `http://backend:8082/actuator/prometheus`. |
| Frontend | [http://localhost:3001](http://localhost:3001) | В новой локальной базе backend есть `admin` / `admin123` и `viewer` / `viewer123`. Роль администратора нужна для публикаций. |
| Backend API | [Swagger UI](http://localhost:8080/swagger-ui/index.html) | JWT выдаёт `POST /api/auth/login`. Демоскрипт получает токен автоматически. |

После инициализации пароль Grafana хранится в её базе в volume `grafana_data`. Если пароль меняли в Grafana, используй новый пароль. Изменение строки в `.env` при существующем volume само по себе пароль учётной записи не обновляет. При доступе к аккаунту его можно поменять через настройки пользователя Grafana. Для восстановления доступа предусмотрена команда `grafana cli admin reset-admin-password`. [Руководство по Grafana CLI](https://grafana.com/docs/grafana/latest/administration/cli/)

## 4. Посмотреть исходные метрики и сгенерировать события

В Compose management-порт `8082` доступен внутри `qa-news-network`. Получить ответ Actuator с хоста можно через уже запущенный контейнер Prometheus:

```powershell
docker compose --profile monitoring exec -T prometheus wget -qO- http://backend:8082/actuator/health
docker compose --profile monitoring exec -T prometheus wget -qO- http://backend:8082/actuator/prometheus
```

Чтобы увидеть только счётчики публикации:

```powershell
docker compose --profile monitoring exec -T prometheus wget -qO- http://backend:8082/actuator/prometheus |
    Select-String '^news_(published|publication_failures)_total'
```

Сначала дождись `UP` в Targets, чтобы Prometheus успел снять значения до начала демонстрации. Затем запусти:

```powershell
.\monitoring\scripts\generate-demo-traffic.ps1
```

При запросе учётных данных введи пароль **backend**. Для стандартного локального пользователя `admin` это `admin123`. Скрипт также поддерживает переменную окружения `QA_NEWS_ADMIN_PASSWORD` и параметры `-BaseUrl` и `-AdminUsername`. Токен используется внутри скрипта. Демо занимает около минуты, очищает созданные записи и даёт ожидаемый прирост счётчиков:

| Счётчик | Прирост за один запуск |
| --- | --- |
| `news_published_total` | `+3` |
| `news_publication_failures_total{reason="invalid_status"}` | `+3` |
| `news_publication_failures_total{reason="not_found"}` | `+1` |

Подожди 10–20 секунд после завершения, затем повтори команду со счётчиками или открой панель **News Business Metrics**. Для сравнения абсолютных значений используй один экземпляр backend до и после демо, по возможности без параллельных автотестов.

## 5. Выполнить запросы в Prometheus

1. Открой [Targets](http://127.0.0.1:9090/targets) и проверь состояние цели.
2. Открой [Query](http://127.0.0.1:9090/query) и вставь выражение PromQL в редактор.
3. Нажми **Execute**. Вкладка **Table** показывает результат на выбранный момент. **Graph** показывает его изменение во времени. Для демонстрации удобно выбрать окно в 5–15 минут. [Основы запросов Prometheus](https://prometheus.io/docs/prometheus/latest/querying/basics/)

**Доступность backend.** Значение `1` означает успешный последний опрос цели, `0` — неуспешный.

```promql
up{job="qa-news-service"}
```

**Запросы к API в секунду.** Окно `[2m]` даёт запросу достаточно измерений при опросе каждые 10 секунд.

```promql
sum(rate(http_server_requests_seconds_count{job="qa-news-service",uri=~"/api/.*"}[2m]))
```

**p95 времени ответа в миллисекундах.** Около 95% запросов в окне уложились в оценённое время. Для вычисления используются buckets HTTP-гистограммы.

```promql
1000 * histogram_quantile(
  0.95,
  sum by (le) (
    rate(http_server_requests_seconds_bucket{job="qa-news-service",uri=~"/api/.*"}[2m])
  )
)
```

**Счётчики публикации.** Первый запрос показывает накопленное значение, второй — ошибки по причинам, третий — оценку прироста за пять минут. `increase()` экстраполирует значение по границам окна, поэтому результат может быть дробным. Для точного сравнения демо смотри разницу двух значений одного счётчика, снятых до и после.

```promql
news_published_total{job="qa-news-service"}
```

```promql
news_publication_failures_total{job="qa-news-service"}
```

```promql
increase(news_published_total{job="qa-news-service"}[5m])
```

**Соединения и Kafka.** Первый запрос показывает потоки в ожидании соединения. Второй показывает число отправленных producer-записей с момента запуска приложения. Демо отправляет события публикации и последующей архивации, поэтому число Kafka-записей может быть выше числа публикаций.

```promql
sum by (pool) (hikaricp_connections_pending{job="qa-news-service"})
```

```promql
sum by (instance) (kafka_producer_record_send_total{job="qa-news-service"})
```

## 6. Пользоваться дашбордом Grafana

1. Войди в Grafana и открой **Dashboards → QA News Service → QA News Service — Application Monitoring**. Можно использовать [прямую ссылку](http://127.0.0.1:3000/d/qa-news-application/qa-news-service-application-monitoring).
2. В правом верхнем углу выбери **Last 5 minutes** или **Last 15 minutes**. **Refresh** обновляет данные сразу, интервал `10s` включает автоматическое обновление.
3. Запусти демо и сравни панели за один интервал. В **HTTP API** видны запросы, p95 и ошибки. В **JVM** — heap, сборки мусора, CPU и потоки. В **Database** — состояние соединений. В **Kafka** — отправка, ошибки и повторы. В **Business Metrics** — результат публикаций.
4. Наведи курсор на график, чтобы увидеть значение на конкретный момент. Чтобы посмотреть исходный результат, открой меню панели и выбери **Inspect → Data** или вкладку **Query** в инспекторе. [Инспектор панелей Grafana](https://grafana.com/docs/grafana/latest/visualizations/panels-visualizations/panel-inspector/)
5. Для отдельного запроса открой **Explore**, выбери источник **Prometheus**, переключи редактор в режим **Code**, вставь PromQL и нажми **Run query**. Исследование в Explore не требует правки дашборда. [Руководство по Explore](https://grafana.com/docs/grafana/latest/visualizations/explore/get-started-with-explore/)

Дашборд использует переменную Grafana `$__rate_interval`, которую Grafana подставляет на основе интервала сбора и масштаба графика. Если копируешь PromQL из панели в Prometheus, замени её на фиксированное окно, например `[2m]` вместо `[$__rate_interval]`.

[Скриншот рабочего дашборда](../images/grafana-dashboard.png) показывает все десять панелей с данными демонстрации.

## 7. Остановить, перезапустить или пересоздать контейнеры

| Действие | Команда |
| --- | --- |
| Остановить только мониторинг. Backend, frontend, Kafka и PostgreSQL продолжат работать | `docker compose --profile monitoring stop prometheus grafana` |
| Снова поднять мониторинг | `docker compose --profile monitoring up -d prometheus grafana` |
| Перечитать изменённый `prometheus.yml` | `docker compose --profile monitoring restart prometheus` |
| Перечитать provisioning источника Grafana | `docker compose --profile monitoring restart grafana` |
| Остановить и удалить контейнеры проекта с профилем мониторинга, сохранив именованные volumes | `docker compose --profile monitoring down` |

После `stop prometheus grafana` Spring-профиль backend остаётся активным. Чтобы вернуться к обычному запуску, убери значение `monitoring` из `SPRING_PROFILES_ACTIVE`, убери `FRONTEND_PORT=3001` из `.env` и выполни `docker compose up -d`. Frontend вернётся на `3000`.

В `prometheus_data` хранится история примерно за семь дней. `grafana_data` хранит настройки и учётные записи Grafana. Именованные volumes переживают остановку, перезапуск и пересоздание контейнеров. Параметр `down -v` удаляет эти volumes вместе с `postgres_data`, то есть уничтожает и историю метрик, и локальную базу новостей.

## 8. Диагностика

| Симптом | Что проверить |
| --- | --- |
| Compose не может занять порт `3000` | Проверь `FRONTEND_PORT=3001` и выполни полный `up -d` с профилем. Если порт занят другой программой, определи её через `Get-NetTCPConnection -LocalPort 3000`. |
| Grafana выходит сразу после запуска | Проверь логи `grafana` и непустой `GRAFANA_ADMIN_PASSWORD` в корневом `.env`. Повтори `docker compose --profile monitoring up -d grafana` после правки. |
| В Targets долго стоит `DOWN` | Посмотри ошибку цели и `docker compose --profile monitoring logs --tail 100 backend prometheus`. Проверь Spring-профиль, адрес `backend:8082` и доступ к `/actuator/health` из контейнера Prometheus. |
| Страница `localhost:8080/actuator/prometheus` возвращает ошибку | Это порт бизнес-API. Для просмотра Actuator используй команду `exec` из раздела 4. |
| Grafana не показывает ни одной метрики | Проверь `up{job="qa-news-service"}` в Prometheus, диапазон времени в Grafana и выбранный источник `Prometheus`. Его внутренний URL — `http://prometheus:9090`. |
| У панели HTTP или Kafka написано `No data` | Выполни демо и дождись следующих scrape. Для `rate()` нужно несколько измерений. Kafka Producer появляется после первой отправки, а средняя длительность GC — после реальной паузы сборщика. |
| Счётчики публикации снова около нуля | Проверь, перезапускался ли backend. Текущее значение начинается заново. Предыдущий участок графика доступен в пределах окна хранения Prometheus. |

При запуске Spring Boot из IntelliJ IDEA вместо контейнера `backend` включи профиль `monitoring` в настройках запуска, укажи `host.docker.internal:8082` в [настройке scrape](../../monitoring/prometheus/prometheus.yml) и перезапусти Prometheus. Используй [инструкцию для IntelliJ в README](../../README.md#запуск-в-docker-desktop) для привязки на Windows, если контейнеру недоступен loopback хоста.
