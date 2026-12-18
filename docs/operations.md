# Эксплуатация `subscription-billing`

Сводка конфигурации, таблиц реляционного хранилища, событий транзакционного аудита и outbox. Описание предметной модели и HTTP API приведено в [`README.md`](../README.md).

## Свойства конфигурации (`application.properties`)

| Свойство | Значение по умолчанию | Назначение |
|---|---|---|
| `spring.application.name` | `subscription-billing` | Имя сервиса в контексте Spring Boot |
| `spring.datasource.url` | `jdbc:h2:mem:billing;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1` | Встроенная БД H2 в режиме совместимости с PostgreSQL |
| `spring.datasource.driver-class-name` | `org.h2.Driver` | JDBC-драйвер хранилища |
| `spring.sql.init.mode` | `never` | Скрипты инициализации Spring выключены: схему создают миграции Flyway |
| `billing.gateway.base-url` | `http://localhost:8099` | Адрес платёжного шлюза |
| `billing.gateway.connect-timeout` | `PT1S` | Таймаут соединения со шлюзом |
| `billing.gateway.read-timeout` | `PT2S` | Таймаут ответа шлюза |
| `billing.gateway.max-attempts` | `3` | Вызовов шлюза на одну операцию: первый и повторы после временной ошибки |
| `billing.gateway.initial-backoff` | `PT0.2S` | Пауза перед вторым вызовом; каждая следующая вдвое больше |
| `billing.gateway.currency` | `USD` | Валюта списаний |
| `billing.gateway.webhook-secret` | `${BILLING_GATEWAY_WEBHOOK_SECRET:local-dev-secret}` | Ключ подписи вебхуков HMAC-SHA256; в эксплуатации задаётся переменной окружения |
| `billing.gateway.signature-tolerance` | `PT5M` | Допустимое расхождение момента подписи и часов сервиса |
| `billing.gateway.webhook-max-body-size` | `64KB` | Предел тела вебхука (`DataSize`: `64KB` — 65 536 байт); тело больше — `413 PAYLOAD_TOO_LARGE` до проверки подписи |
| `billing.payments.stuck-after` | `PT15M` | Платёж или возврат `PENDING` старше этого проверяет сверка; должен быть больше цепочки вызовов (с умолчаниями до 3 × (1 с + 2 с) + 0,6 с = 9,6 с) |
| `billing.payments.reconcile-interval` | `PT1M` | Период фоновой сверки; первый прогон — через интервал после старта |
| `billing.outbox.publish-interval` | `PT1S` | Период фоновой публикации outbox |

## Переменные окружения

| Переменная | Свойство | Назначение |
|---|---|---|
| `BILLING_GATEWAY_WEBHOOK_SECRET` | `billing.gateway.webhook-secret` | Секрет подписи вебхуков шлюза; без переменной действует `local-dev-secret` только для локального запуска. Значение не пишется в журнал, ответы, аудит и outbox |

Фоновые задачи сверки и публикации идут по очереди на одном потоке автонастроенного планировщика и рассчитаны на один
экземпляр сервиса.

## Реляционная схема (миграции Flyway `src/main/resources/db/migration`)

Схему создаёт Flyway при старте: `V1__baseline.sql` — исходные таблицы, `V2__payments.sql` — платежи, возвраты, outbox
и принятые события вебхука. Применённые версии записаны в `flyway_schema_history` (строки с `version IS NOT NULL`);
файл уже применённой миграции не меняется, правка схемы — новая версия `V<n>__<имя>.sql`.

| Таблица | Ключи и ограничения | Назначение |
|---|---|---|
| `plans` | `PRIMARY KEY (code)` | Каталог тарифных планов (`MONTHLY` / `ANNUAL`, базовая ставка за место, квота за место, ставка перерасхода) |
| `accounts` | `PRIMARY KEY (id)`, `UNIQUE (external_ref)` | Организации-клиенты и их статус (`ACTIVE`, `SUSPENDED`) |
| `subscriptions` | `PRIMARY KEY (id)`, `FOREIGN KEY (account_id, plan_code)`, поле `version` | Подписки, границы текущего периода `[period_start, period_end)` и версия оптимистической блокировки |
| `usage_records` | `PRIMARY KEY (id)`, `UNIQUE (subscription_id, idempotency_key)` | События потребления ресурсов с защитой от дублей |
| `invoices` | `PRIMARY KEY (id)`, `FOREIGN KEY (subscription_id, account_id)` | Выставленные счета (`RECURRING`, `OVERAGE`) и их статус (`OPEN`, `PAID`, `VOID`) |
| `invoice_lines` | `PRIMARY KEY (id)`, `FOREIGN KEY (invoice_id) ON DELETE CASCADE` | Строки счёта в порядке `line_order` |
| `audit_events` | `PRIMARY KEY (id)`, `UNIQUE (seq)` | Журнал доменных событий, записываемый в одной транзакции с изменением состояния |
| `payments` | `PRIMARY KEY (id)`, `UNIQUE (seq)`, `UNIQUE (invoice_id, idempotency_key)`, `FOREIGN KEY (invoice_id, account_id)`, индекс `(status, created_at)` | Платежи счетов через шлюз: сумма, возвращённая сумма, статус (`PENDING`, `SUCCEEDED`, `FAILED`, `PARTIALLY_REFUNDED`, `REFUNDED`), `charge_id`, причина отказа, число вызовов списания |
| `refunds` | `PRIMARY KEY (id)`, `UNIQUE (seq)`, `UNIQUE (payment_id, idempotency_key)`, `FOREIGN KEY (payment_id)`, индекс `(status, created_at)` | Возвраты платежей: сумма, статус (`PENDING`, `SUCCEEDED`, `FAILED`), `gateway_refund_id`, причина отказа |
| `outbox_events` | `PRIMARY KEY (id)`, `UNIQUE (seq)`, индекс `(published_at, seq)` | События для других сервисов: `aggregate_type`, `aggregate_id`, `event_type`, `payload` (JSON), `created_at`, `published_at` (`NULL` до публикации) |
| `payment_gateway_events` | `PRIMARY KEY (event_id)` | Принятые события вебхука шлюза: тип, `merchant_reference`, `charge_id`, `occurred_at`, `received_at` |
| `flyway_schema_history` | таблица Flyway | История применённых миграций |

## События аудита

| `entity_type` | `event_type` | Когда записывается |
|---|---|---|
| `ACCOUNT` | `ACCOUNT_CREATED` | Создание организации |
| `ACCOUNT` | `ACCOUNT_SUSPENDED` | Перевод активной организации в `SUSPENDED` |
| `ACCOUNT` | `ACCOUNT_ACTIVATED` | Возврат приостановленной организации в `ACTIVE` |
| `SUBSCRIPTION` | `SUBSCRIPTION_CREATED` | Оформление новой подписки |
| `SUBSCRIPTION` | `SUBSCRIPTION_PAUSED` | Приостановка активной подписки |
| `SUBSCRIPTION` | `SUBSCRIPTION_RESUMED` | Возобновление приостановленной подписки |
| `SUBSCRIPTION` | `SUBSCRIPTION_CANCELED` | Отмена подписки |
| `SUBSCRIPTION` | `PERIOD_CLOSED` | Закрытие расчётного периода и переход к следующему |
| `INVOICE` | `INVOICE_ISSUED` | Выпуск счёта (`RECURRING` или `OVERAGE`) |
| `INVOICE` | `INVOICE_PAID` | Оплата открытого счёта: вручную (`POST /api/invoices/{invoiceId}/pay`) или успешным платежом через шлюз (payload `total=…`) |
| `INVOICE` | `INVOICE_VOIDED` | Аннулирование открытого счёта |
| `PAYMENT` | `PAYMENT_SUCCEEDED` | Успешное списание по платежу: ответ шлюза, вебхук или сверка (payload `invoiceId=…,amount=…,chargeId=…`) |
| `PAYMENT` | `PAYMENT_REFUNDED` | Успешный возврат по платежу (payload `refundId=…,amount=…,refundedTotal=…`) |

## События outbox

Событие пишется в таблицу `outbox_events` в той же транзакции, что и смена состояния. Фоновая задача раз в
`billing.outbox.publish-interval` берёт до 100 неопубликованных событий в порядке `seq`, передаёт каждое адаптеру
публикации вне транзакции и ставит `published_at`; сбой публикации останавливает партию на этом событии, следующий
прогон начинает с него. Адаптер публикации пишет событие в журнал сервиса (`id`, `seq`, `eventType`, `aggregateType`,
`aggregateId`, `payload`). Деньги в `payload` — строки с двумя знаками, моменты — ISO-8601 в UTC. Ручная оплата
`POST /api/invoices/{invoiceId}/pay` события outbox не пишет.

| `event_type` | `aggregate_type`, `aggregate_id` | `payload` | Когда записывается |
|---|---|---|---|
| `INVOICE_PAID` | `INVOICE`, `invoiceId` | `{"invoiceId", "accountId", "subscriptionId", "paymentId", "amount", "paidAt"}` | Платёж `SUCCEEDED` оплатил счёт; не больше одного раза на счёт |
| `PAYMENT_FAILED` | `PAYMENT`, `paymentId` | `{"paymentId", "invoiceId", "reason"}` | Платёж `FAILED`: `DECLINED:<код>`, `GATEWAY_REJECTED:<HTTP-код>`, `NOT_CHARGED` |
| `PAYMENT_REFUNDED` | `PAYMENT`, `paymentId` | `{"paymentId", "refundId", "amount", "refundedTotal"}` | Возврат `SUCCEEDED` |
