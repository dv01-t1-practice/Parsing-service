# Parsing service

Сервис рыночных данных DV01 Calc. Он снимает с MOEX ISS данные облигаций (цену, доходность, дюрацию, купоны и график
выплат) и курсы валют к рублю и сохраняет их как снимки, по которым risk service считает DV01. Облигации снимаются
только по запросу расчёта и не чаще раза в день: снимок, сделанный в текущем дне по Москве (00:00–24:00 GMT+3),
используется повторно. Курсы всех валют снимаются в 00:00 по Москве и при запуске сервиса.

## Место в архитектуре

- Risk service запрашивает облигации через Kafka: parsing service читает `parsing.requests` пачками до 10 запросов и
  отвечает в `parsing.results` снимком или причиной ошибки, например что облигации нет на MOEX. Запрос с неверным
  ISIN получает ответ сразу, без обращения к MOEX.
- Через API gateway frontend получает снимки (страница рыночных данных расчёта, курсы валют) и проверяет ISIN
  облигации перед добавлением сделки.
- Данные берутся с https://iss.moex.com (Market data provider на схеме). Запросы идут по одному, с паузой не меньше
  0,3 секунды, и повторяются при сбоях. Сертификаты MOEX подписаны Russian Trusted CA, поэтому они лежат в
  `src/main/resources/certificates`.
- Своя база PostgreSQL: `currency_snapshots`, `instrument_snapshots`, `bond_snapshots`, `bond_cash_flows`. Схему
  создаёт Flyway (`src/main/resources/db/migration`).

Схема всего проекта — в README репозитория
[documentation](https://gitlab.com/team-anonyms/dv01-calculation-module/documentation).

## API

Пути начинаются с `/api/v1`, gateway передаёт их без изменений. Документация — Swagger UI на `/q/swagger-ui`.

| Метод и путь | Что делает |
|---|---|
| `GET /snapshot/{snapshotId}` | снимок облигации, по которому сделан расчёт |
| `GET /snapshot/{snapshotId}/currency` | курсы валют, которые использовал этот расчёт |
| `GET /snapshot/currency?date=&currency=` | курсы за день (по умолчанию сегодня), все или одной валюты по коду ISO 4217 |
| `GET /snapshot/currency/{currencySnapshotId}` | снимок курса по ID |
| `GET /instrument/{isin}` | поиск облигации на MOEX: ISIN, SECID и названия |

Ответы `GET /instrument/{isin}` с ошибкой:
- 400 — ISIN неверный: не 12 символов, не тот формат или не совпала контрольная цифра;
- 404 — такого ISIN на MOEX нет;
- 422 — бумага найдена, но это не облигация;
- 503 — MOEX недоступна.

## Локальный запуск

Нужны JDK 25, Maven 3.9, Docker и доступ к https://iss.moex.com.

1. Запустите базу и Kafka из репозитория documentation (как заполнить его `.env` — в его README):
   ```bash
   docker compose up -d parsing-db kafka-init
   ```
2. Создайте в корне этого репозитория файл `.env`: Quarkus читает его при запуске, а git его игнорирует.
   ```properties
   QUARKUS_HTTP_PORT=8083
   POSTGRES_DB=jdbc:postgresql://localhost:5442/parsing_db
   POSTGRES_USER=postgres
   POSTGRES_PASSWORD=admin
   KAFKA_BOOTSTRAP_SERVERS=localhost:9094
   ```
   Пароль должен совпадать с `.env` репозитория documentation (по умолчанию `admin`). Порт 8083 — адрес parsing
   service, который gateway в dev-режиме использует по умолчанию. Учётная запись MOEX (`MOEX_USERNAME`,
   `MOEX_PASSWORD`) необязательна: без неё ISS отдаёт те же данные с задержкой 15 минут.
3. Запустите сервис в dev-режиме, он подхватывает изменения кода без перезапуска:
   ```bash
   mvn quarkus:dev
   ```
   При первом запуске Flyway создаст таблицы. Swagger UI — http://localhost:8083/q/swagger-ui. Проверка облигации:
   http://localhost:8083/api/v1/instrument/RU000A1038V6.

## Тесты

```bash
mvn test
```

Тестам не нужны Docker и сеть: ответы MOEX лежат в `src/test/resources/moex`.

## CI/CD

`.gitlab-ci.yml`:
- на merge request и на `main` запускаются тесты;
- на `main` собирается нативный образ (Mandrel) и публикуется в Docker Hub как
  `kekishev/stock-calculator-parsing-service:latest`;
- затем на сервере выполняются `docker compose pull parsing-service` и `docker compose up -d --no-deps parsing-service`.

Переменные GitLab для пайплайна описаны в README репозитория documentation.
