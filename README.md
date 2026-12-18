# subscription-billing

Сервис биллинга подписок и квот потребления для корпоративных клиентов: тарифные планы, организации, жизненный цикл
подписок, идемпотентный приём событий потребления, выставление счетов и их оплата через внешний платёжный шлюз,
частичные возвраты, транзакционный аудит и outbox событий для других сервисов.

Стек: Java 21, Gradle 8.14 (`./gradlew`), Spring Boot 4.0.7, Spring JDBC (`JdbcClient`), H2 (режим PostgreSQL), JUnit 6.

```bash
./gradlew test
./gradlew bootRun
```

Эксплуатационные параметры, схема таблиц, события аудита и outbox описаны в [`docs/operations.md`](docs/operations.md).

## Пакеты `com.example.billing`

| Пакет | Назначение | Разрешённые зависимости |
|---|---|---|
| `domain` | `Money`, `Plan`, `Account`, `Subscription`, `UsageRecord`, `Invoice`, `AuditEvent`, `SubscriptionPolicy`, `InvoiceCalculator`, `Payment`, `Refund`, `OutboxEvent`, `PaymentLifecycle`, `RefundLifecycle` | нет |
| `application` | транзакционные сервисы, порты хранилищ и шлюза, валидация входа, `BillingException`; оркестраторы платежа, возврата, вебхука и сверки без транзакций и шаги записи (`PaymentLedger`, `RefundLedger`, `WebhookLedger`) с транзакциями | `domain` |
| `adapter.persistence` | SQL-репозитории на `JdbcClient` поверх миграций Flyway (`db/migration`) | `application`, `domain` |
| `adapter.web` | HTTP-контроллеры, JSON-представления, маппинг ошибок | `application`, `domain` |
| `adapter.gateway` | HTTP-клиент шлюза на `RestClient` с таймаутами, классификация ответов, разбор тела вебхука | `application`, `domain` |
| `adapter.scheduling` | фоновые задачи сверки и публикации outbox; только вызывают сервисы | `application` |
| `adapter.outbox` | публикация событий outbox в журнал сервиса | `application`, `domain` |
| `config` | сборка бинов инфраструктуры (`Clock`, `IdGenerator`, репозитории) и сервисов, свойства `billing.*`, `@EnableScheduling` | `adapter`, `application`, `domain` |

## Инварианты и соглашения

- Деньги хранятся в `Money` (`NUMERIC(14, 2)`), всегда два десятичных знака, округление `HALF_EVEN`. В JSON денежные поля передаются строкой `"120.50"`; значения с числом дробных знаков больше двух отвергаются.
- Время читается только через бин `Clock` (UTC). Расчётный период подписки — полуинтервал дат `[periodStart, periodEnd)` в UTC: один календарный месяц для `MONTHLY` и один год для `ANNUAL`.
- У активной организации (`AccountStatus.ACTIVE`) одновременно допускается не более одной неотменённой подписки (`ACTIVE` или `PAUSED`).
- Стоимость периода по тарифу составляет `seats × basePrice`, включённая квота периода — `seats × includedUnits`. При создании подписки в той же транзакции выпускается счёт `RECURRING` в статусе `OPEN`.
- Приём потребления идемпотентен по паре `(subscriptionId, idempotencyKey)`: первая запись возвращает `201` (`replayed: false`), повтор с теми же `metric`, `units`, `recordedAt` — `200` (`replayed: true`), повтор с другими параметрами — `409 IDEMPOTENCY_CONFLICT`.
- Закрытие периода (`close-period`) доступно для `ACTIVE`-подписки при `today >= periodEnd` (UTC): при `usedUnits > seats × includedUnits` выпускается счёт `OVERAGE`, период подписки сдвигается вперёд с проверкой оптимистической версии `version`, выпускается счёт `RECURRING` следующего периода.
- Любой отказ возвращается в формате `{"error": "<КОД>", "detail": "<подробность>"}`: `400 VALIDATION` (`detail` — имя поля или `body`), `401` неверная подпись вебхука, `413 PAYLOAD_TOO_LARGE` тело вебхука сверх предела (`detail` — `body`), `404 NOT_FOUND`, `409` конфликт уникальности, версии или блокировки, `422` нарушение бизнес-правила. Таймаут блокировки строки и другая временная ошибка конкурентного доступа к БД дают `409 CONCURRENT_MODIFICATION` (`detail` — `transaction`): запрос можно повторить.
- Платёж по счёту всегда на полный `total`, идемпотентен по паре `(invoiceId, idempotencyKey)` (ключ хранится после trim): повтор возвращает `200` с текущим состоянием платежа и `"replayed": true` без вызова шлюза. У счёта одновременно не больше одного платежа `PENDING`. Платёж записывается `PENDING` в своей транзакции, шлюз вызывается вне транзакции БД, итог записывается следующей транзакцией. Новый платёж или возврат отвечает `202`, пока он `PENDING`, иначе `201`.
- Временная ошибка шлюза (`429`, `5xx`, таймаут, обрыв соединения, нечитаемый или неполный ответ) повторяется не больше `billing.gateway.max-attempts` вызовов с паузой `initial-backoff × 2^(n−1)` перед `n+1`-м вызовом и одним `Idempotency-Key`; `400`, `409`, `422` — отказ без повторов (`FAILED`, `GATEWAY_REJECTED:<код>`). Исчерпанные повторы оставляют запись `PENDING`: исход неизвестен, её закрывает вебхук или сверка.
- Успешное списание в одной транзакции переводит платёж в `SUCCEEDED`, счёт в `PAID`, пишет outbox `INVOICE_PAID` и аудит `PAYMENT_SUCCEEDED` и `INVOICE_PAID`; отказ — платёж `FAILED` с `failureReason` и outbox `PAYMENT_FAILED`, счёт остаётся `OPEN`, новая попытка с другим ключом разрешена. Переход из `PENDING` условный: запись, уже закрытую вебхуком или сверкой, шаг не меняет и ничего больше не пишет.
- Каждый шаг, который меняет счёт или решает судьбу его платежа (создание платежа, ручные `pay` и `void`, запись итога), начинается с блокировки строки счёта; создание и итог возврата — с блокировки строки платежа. Ручные `pay` и `void` отвечают `409 PAYMENT_IN_PROGRESS`, пока у счёта есть платёж `PENDING`.
- Тело вебхука не длиннее `billing.gateway.webhook-max-body-size` (64 KiB): заявленный `Content-Length` сверх предела отклоняется без чтения, тело без заявленной длины читается до байта сверх предела; отказ `413 PAYLOAD_TOO_LARGE` наступает раньше проверки подписи, ничего не сохраняется.
- Вебхук шлюза принимается только с заголовком `Gateway-Signature: t=<секунды Unix>,v1=<hex>`: подпись HMAC-SHA256 по `<t>.<сырое тело>` с секретом `billing.gateway.webhook-secret` проверяется до разбора тела и сравнивается за постоянное время, `t` не дальше `billing.gateway.signature-tolerance` от часов сервиса. Событие обрабатывается в одной транзакции и сохраняется первым шагом: повторная или параллельная доставка того же `eventId` даёт `DUPLICATE`, у счёта не больше одного события `INVOICE_PAID` за всё время.
- Частичный возврат идемпотентен по `(paymentId, idempotencyKey)`, повтор сравнивает сумму как деньги. Сумма успешных и ожидающих возвратов не превышает сумму платежа и под параллельными запросами; после возврата счёт остаётся `PAID`.
- Сверка раз в `billing.payments.reconcile-interval` и по `POST /api/payments/reconcile` проверяет платежи и возвраты `PENDING` старше `billing.payments.stuck-after`: до 100 платежей и до 100 возвратов за прогон, сначала платежи, один запрос статуса на запись без повторов.
- Событие outbox пишется в той же транзакции, что и смена состояния; фоновая задача публикует неопубликованные события в порядке `seq` и отмечает `published_at`. Доставка — «хотя бы один раз»; публикация и сверка рассчитаны на один экземпляр сервиса.

## HTTP API

| Метод и путь | Запрос | Ответ и коды отказа |
|---|---|---|
| `POST /api/plans` | `{"code", "name", "tier", "cycle", "basePrice", "includedUnits", "overageUnitPrice"}` | `201` тариф; `409 DUPLICATE_PLAN_CODE` |
| `GET /api/plans?activeOnly=false` | — | `200` список тарифов |
| `GET /api/plans/{code}` | — | `200` тариф; `404 NOT_FOUND` |
| `POST /api/plans/{code}/deactivate` | — | `200` деактивированный тариф |
| `POST /api/accounts` | `{"externalRef", "name"}` | `201` организация; `409 DUPLICATE_EXTERNAL_REF` |
| `GET /api/accounts/{accountId}` | — | `200` организация; `404 NOT_FOUND` |
| `POST /api/accounts/{accountId}/suspend` | — | `200` организация (`SUSPENDED`) |
| `POST /api/accounts/{accountId}/activate` | — | `200` организация (`ACTIVE`) |
| `GET /api/accounts/{accountId}/invoices` | — | `200` счета организации по времени выпуска |
| `POST /api/subscriptions` | `{"accountId", "planCode", "seats", "startDate"}` | `201` `{"subscription", "initialInvoice"}`; `409 ACTIVE_SUBSCRIPTION_EXISTS`; `422 ACCOUNT_SUSPENDED`, `PLAN_INACTIVE` |
| `GET /api/subscriptions/{subscriptionId}` | — | `200` подписка |
| `POST /api/subscriptions/{subscriptionId}/pause` | — | `200` подписка; `422 SUBSCRIPTION_NOT_ACTIVE` |
| `POST /api/subscriptions/{subscriptionId}/resume` | — | `200` подписка; `422 SUBSCRIPTION_NOT_PAUSED` |
| `POST /api/subscriptions/{subscriptionId}/cancel` | — | `200` подписка; `422 SUBSCRIPTION_ALREADY_CANCELED` |
| `POST /api/subscriptions/{subscriptionId}/close-period` | — | `200` `{"subscription", "renewalInvoice", "overageInvoice"}`; `422 SUBSCRIPTION_NOT_ACTIVE`, `PERIOD_NOT_ENDED` |
| `POST /api/subscriptions/{subscriptionId}/usage` | `{"idempotencyKey", "metric", "units", "recordedAt"}` | `201` новая запись / `200` повтор; `409 IDEMPOTENCY_CONFLICT`; `422 SUBSCRIPTION_NOT_ACTIVE`, `USAGE_OUTSIDE_PERIOD` |
| `GET /api/subscriptions/{subscriptionId}/usage` | — | `200` записи потребления подписки |
| `GET /api/subscriptions/{subscriptionId}/quota` | — | `200` снимок квоты текущего периода |
| `GET /api/invoices/{invoiceId}` | — | `200` счёт со строками |
| `POST /api/invoices/{invoiceId}/pay` | — | `200` оплаченный счёт (`PAID`); `409 PAYMENT_IN_PROGRESS` (`detail` — `id` платежа `PENDING`); `422 INVOICE_NOT_OPEN` |
| `POST /api/invoices/{invoiceId}/void` | — | `200` аннулированный счёт (`VOID`); `409 PAYMENT_IN_PROGRESS` (`detail` — `id` платежа `PENDING`); `422 INVOICE_NOT_OPEN` |
| `GET /api/audit-events?entityType=…&entityId=…` | — | `200` события аудита сущности в порядке записи |
| `POST /api/invoices/{invoiceId}/payments` | `{"idempotencyKey"}` | `201` платёж `SUCCEEDED` или `FAILED` / `202` `PENDING` / `200` повтор (`"replayed": true`); `404 NOT_FOUND`; `409 PAYMENT_IN_PROGRESS`; `422 INVOICE_NOT_OPEN` |
| `GET /api/invoices/{invoiceId}/payments` | — | `200` платежи счёта в порядке создания; `404 NOT_FOUND` |
| `GET /api/payments/{paymentId}` | — | `200` платёж `{"id", "invoiceId", "accountId", "amount", "refundedAmount", "status", "chargeId", "failureReason", "attempts", "createdAt", "updatedAt", "replayed"}`; `404 NOT_FOUND` |
| `POST /api/payments/{paymentId}/refunds` | `{"idempotencyKey", "amount"}` | `201` возврат `SUCCEEDED` или `FAILED` / `202` `PENDING` / `200` повтор; `404 NOT_FOUND`; `409 IDEMPOTENCY_CONFLICT`; `422 PAYMENT_NOT_REFUNDABLE`, `REFUND_EXCEEDS_PAYMENT` (`detail` — остаток) |
| `GET /api/payments/{paymentId}/refunds` | — | `200` возвраты `{"id", "paymentId", "amount", "status", "gatewayRefundId", "failureReason", "createdAt", "updatedAt", "replayed"}` в порядке создания; `404 NOT_FOUND` |
| `POST /api/payments/reconcile` | — | `200` `{"checked", "succeeded", "failed", "stillPending"}` |
| `POST /api/payment-gateway/webhooks` | сырое тело `{"eventId", "type", "chargeId", "merchantReference", "occurredAt", "declineCode"}`, заголовок `Gateway-Signature` | `200` `{"eventId", "outcome"}` (`APPLIED`, `DUPLICATE`, `UNKNOWN_PAYMENT`, `ALREADY_FINAL`); `413 PAYLOAD_TOO_LARGE` (тело сверх 64 KiB); `401 INVALID_SIGNATURE`, `STALE_SIGNATURE`; `400 VALIDATION` |
