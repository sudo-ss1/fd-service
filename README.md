# FD Service: Fixed Deposit Creation with Safe Retries

A Spring Boot service that opens fixed deposits through a bank API **without ever creating a duplicate FD on retry, losing a result on timeout, or writing customer data to logs**.

The service is **stateless**. Retries are safe because every request maps to a **deterministic bank `transactionRef`**, and the service always **asks the bank first** before it creates anything.

- Java 17+, Spring Boot 3.5, Maven (wrapper included)
- Bank calls go through an `@HttpExchange` interface backed by `RestClient`, with timeouts and the URL taken from configuration
- Resilience4j circuit breaker (and a retry that applies only to status reads), visible on Actuator
- A fake bank under `/fake-bank`, in its own package, called over real HTTP
- 50 JUnit 5 tests, including one or more for every row of the scenario table

---

## How to run

Prerequisite: JDK 17 or later. Maven doesn't need to be installed, because the wrapper downloads it.

```bash
./mvnw test              # run all tests (~25 s; some tests wait on the 2 s timeout on purpose)
./mvnw spring-boot:run   # start on http://localhost:8080
```

On Windows, use `mvnw.cmd` instead of `./mvnw`.

Alternatively: `./mvnw package && java -jar target/fd-service-1.0.0.jar`

### With Docker (no JDK needed)

Build and run the app from the included `Dockerfile` (multi-stage: builds with JDK 17, runs on a JRE as a non-root user):

```bash
docker build -t fd-service .                 # also runs all the tests; a failing test fails the build
docker run --rm -p 8080:8080 fd-service      # start on http://localhost:8080
```

To build without the tests: `docker build --build-arg SKIP_TESTS=true -t fd-service .`

To run only the tests in a container, without building an image:

```bash
docker run --rm -v "$PWD":/app -v fd-m2:/root/.m2 -w /app eclipse-temurin:17-jdk ./mvnw test
```

The `fd-m2` volume caches Maven downloads between runs. That container runs as root, so `target/` ends up owned by root; remove it with `docker run --rm -v "$PWD":/app alpine rm -rf /app/target`.

Configuration is in `src/main/resources/application.properties`:

| Property | Default | Meaning |
|---|---|---|
| `bank.base-url` | `http://localhost:${server.port}/fake-bank` | Bank URL (the in-app fake bank by default) |
| `bank.connect-timeout` | `1s` | TCP connect timeout |
| `bank.read-timeout` | `2s` | Time to wait for the bank's answer |
| `deposit.min-amount` | `10` | Minimum deposit amount |
| `fake-bank.slow-delay` | `5s` | Delay of the fake bank's "slow" trigger (amount 999) |
| `resilience4j.circuitbreaker.instances.bank.*` | 5 failures / 30 s | Circuit breaker |
| `resilience4j.retry.instances.bankStatusRead.*` | 2 attempts | Status-read retry |

---

## Sample calls (scenarios 1, 4, 5)

The outputs below are real output from a running instance.

### Scenario 1: valid request → 200 SUCCESS

```bash
curl -i -X POST http://localhost:8080/v1/deposits \
  -H 'Content-Type: application/json' \
  -H 'X-Client-Id: novio' \
  -H 'Idempotency-Key: order-1001' \
  -d '{"customerRef":"CUST-1001","sourceAccount":"501234567890","amount":25000,"tenureMonths":12}'
```
```
HTTP/1.1 200
{"transactionRef":"FD64fabb6187293b50a2","status":"SUCCESS","fdAccountNumber":"FD9000001234","reasonCode":null,"maskedSourceAccount":"XXXXXXXX7890"}
```

### Scenario 4: slow bank (amount 999) → 202 PENDING after ~2 s

```bash
curl -i -X POST http://localhost:8080/v1/deposits \
  -H 'Content-Type: application/json' \
  -H 'X-Client-Id: novio' \
  -H 'Idempotency-Key: order-1002' \
  -d '{"customerRef":"CUST-1001","sourceAccount":"501234567890","amount":999,"tenureMonths":12}'
```
```
HTTP/1.1 202
Location: /v1/deposits/FDa009d29baca338208f
{"transactionRef":"FDa009d29baca338208f","status":"PENDING","fdAccountNumber":null,"reasonCode":null,"maskedSourceAccount":"XXXXXXXX7890"}
```

### Scenario 5: retry of scenario 4 with the same key → 200 SUCCESS, no second FD

Run **the exact same command** as in scenario 4 again:
```
HTTP/1.1 200
{"transactionRef":"FDa009d29baca338208f","status":"SUCCESS","fdAccountNumber":"FD9000001235","reasonCode":null,"maskedSourceAccount":"XXXXXXXX7890"}
```

The caller can also poll instead of retrying:
```bash
curl -i http://localhost:8080/v1/deposits/FDa009d29baca338208f
```

### Other triggers

| Amount | What you get |
|---|---|
| `13` | `200`, `FAILED`, `reasonCode: INSUFFICIENT_FUNDS` |
| `500` | `503`, `BANK_UNAVAILABLE`, `SOFT` (after 5 of these in a row, the circuit opens for 30 s) |
| `tenureMonths: 3` | `400`, `VALIDATION_FAILED`, `HARD`, one error per field |

Circuit breaker state: `curl http://localhost:8080/actuator/circuitbreakers`

---

## How it works

```
Customer app ──HTTP──▶ DepositController ──▶ DepositService ──▶ BankConnector ──▶ BankHttpClient ──HTTP──▶ /fake-bank
                       (validate, map)       (the algorithm)    (breaker, retry,   (@HttpExchange +
                                                                 error mapping)     RestClient, timeouts)
```

### The create algorithm (`DepositService.createDeposit`)

```
ref = "FD" + first18hex( UUIDv3( X-Client-Id + ":" + Idempotency-Key ) )

1. GET bank /transactions/{ref}
     found      → return the bank's result (SUCCESS / FAILED). Do NOT call create.
     not found  → go to 2
2. POST bank /fd   (exactly once, never retried automatically)
     200         → return SUCCESS / FAILED
     read timeout→ 202 PENDING  (bank may have opened it; the next retry will find out in step 1)
     409 DUPLICATE (a concurrent twin won the race) → read status again, return that result
     503 / cannot connect / circuit open → 503 BANK_UNAVAILABLE, SOFT (nothing was opened)
```

Because the reference is a pure function of `(client, key)`, the bank's own records are the source of truth. The service needs no database: a retry, even one landing on a different instance, finds the earlier attempt through the status API.

### Walkthrough: scenario 4 (slow bank)

1. The app sends `POST /v1/deposits` with `Idempotency-Key: order-1002` and amount `999`.
2. The validator accepts the headers and body.
3. The service computes `ref = FDa009d29baca338208f` from `novio:order-1002`.
4. **Status check:** the connector sends `GET /fake-bank/transactions/FDa009…` and gets `404 {"code":"NOT_FOUND"}`. The connector returns `Optional.empty()`. The circuit breaker **ignores** this result (see assumptions).
5. **Create:** the connector sends `POST /fake-bank/fd` once. The fake bank **records the FD as SUCCESS** (`FD9000001235`) and then sleeps 5 s.
6. After 2 s, the JDK HTTP client's read timeout fires. RestClient throws `ResourceAccessException(HttpTimeoutException)`. The connector classifies this as `BankTimeoutException`: the request was sent and no answer came back, so the outcome is unknown. The circuit breaker counts it as a failure.
7. The service does **not** retry and does **not** report failure. It returns `PENDING` with the `transactionRef`.
8. The controller answers `202 Accepted` with `Location: /v1/deposits/FDa009…`. The access log line reads `outcome=PENDING httpStatus=202 durationMs=2023`.
9. Three seconds later the fake bank finishes sleeping and replies to a connection nobody is listening on any more. The FD already exists.

### Walkthrough: scenario 5 (retry of scenario 4)

1. The app retries with the same headers and body.
2. The service computes the **same** `ref = FDa009d29baca338208f`, because the reference is deterministic.
3. **Status check:** `GET /fake-bank/transactions/FDa009…` returns `200 {"status":"SUCCESS","fdAccountNumber":"FD9000001235"}`.
4. The result is found, so the service **does not call create**. It maps the record to the response, using the request's account number masked to `XXXXXXXX7890`.
5. The caller gets `200 SUCCESS` with `FD9000001235`. The bank received one create in total; the test asserts this with `FakeBankLedger.createCallsFor(ref) == 1`.

If the retry arrives while the bank is still processing, the outcome is the same, because the fake bank (like a real one) records the transaction before it answers.

---

## Errors

Every error uses one shape:

```json
{ "reasonCode": "BANK_UNAVAILABLE", "message": "Bank system is unavailable", "rejectType": "SOFT",
  "transactionRef": "FD5ec1f9cb99f73722b2", "errors": [] }
```

| HTTP | reasonCode | rejectType | When |
|---|---|---|---|
| 400 | `VALIDATION_FAILED` | HARD | Bad body or headers, malformed JSON, wrong JSON types (`errors[]` has one entry per field) |
| 404 | `TRANSACTION_NOT_FOUND` | HARD | `GET` for a reference the bank doesn't know |
| 404 | `NOT_FOUND` | HARD | No such endpoint |
| 405 | `METHOD_NOT_ALLOWED` | HARD | Wrong HTTP method for the endpoint |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | HARD | Content-Type isn't JSON |
| 502 | `BANK_ERROR` | SOFT | Bank answered with something unexpected |
| 503 | `BANK_UNAVAILABLE` | SOFT | Bank returned 5xx, couldn't be reached, timed out on a status read, or the circuit is open (`Retry-After: 30` when open) |
| 500 | `INTERNAL_ERROR` | SOFT | Unexpected bug |

A business rejection (amount 13) isn't an error. It's a final result: `200` with `status: FAILED` and `reasonCode: INSUFFICIENT_FUNDS`.

## Circuit breaker

- One Resilience4j breaker named `bank` wraps **both** bank calls.
- Count-based window of 5, 100 % failure threshold, minimum 5 calls. In other words: **the last 5 recorded calls all failed → OPEN for 30 s**. During that time every request that needs the bank gets an immediate `503 BANK_UNAVAILABLE` and the bank is not called. Requests that fail validation still get their 400, and a malformed reference on GET still gets 404, because neither reaches the bank. After 30 s, one trial call decides whether the breaker closes again.
- **Failures:** 5xx, read timeout, connection failure.
- **Not failures:** `200 FAILED`, `409`, other 4xx.
- **Ignored:** a status read that returns `404 NOT_FOUND`.
- Actuator: `/actuator/circuitbreakers`, `/actuator/circuitbreakerevents`, `/actuator/health` (the breaker is reported but doesn't make the app `DOWN`).

## Retries

- **Create is never retried** by the service. It moves money.
- The **status read is retried once** (Resilience4j `bankStatusRead`, 2 attempts, 200 ms apart), and **only on a connection failure** (refused, connect timeout, unknown host). A read timeout isn't retried, so a slow bank can't double the caller's wait. `BankConnectorRetryTest` proves both: the read is called twice, the create once.

## Logging

There is exactly one access line per `/v1` request, written by `DepositRequestLoggingFilter`:

```
deposit_request method=POST route=/v1/deposits transactionRef=FDa009d29baca338208f outcome=PENDING httpStatus=202 durationMs=2023
```

- The line logs the **route template** (`/v1/deposits/{transactionRef}`), never the raw URI, body or headers.
- The `transactionRef` is logged only if it has the service's own format. A caller who pastes an account number into the GET path won't get it echoed to the logs or the response.
- Accounts are masked to the last 4 digits in responses (`XXXXXXXX7890`).
- `toString()` on every object that holds an account number leaves the account out, so an accidental `log.info("{}", request)` can't leak it.
- Error handlers log exception types and reference numbers, never request values. A JSON type error names the field but doesn't echo the bad value.
- `NoAccountNumberInLogsTest` runs every outcome and asserts that the full account number (and the customer ref) never appear in the captured output.

---

## Scenario → test map

| # | Scenario | Test |
|---|---|---|
| 1 | Valid request → 200 SUCCESS | `DepositScenariosTest.scenario1_success` |
| 2 | Same key again → same result, no 2nd create | `DepositScenariosTest.scenario2_retryReturnsSameResultWithoutSecondCreate` |
| 3 | Amount 13 → FAILED, stable on retry | `DepositScenariosTest.scenario3_businessRejectionIsStableOnRetry` |
| 4 | Amount 999 → 202 PENDING | `DepositScenariosTest.scenario4_slowBankGivesPending` |
| 5 | Retry of 4 → 200 SUCCESS via status API, one FD | `DepositScenariosTest.scenario5_retryAfterTimeoutFindsTheFd` |
| 6 | Amount 500 → 503 SOFT | `DepositScenariosTest.scenario6_bankDown` |
| 7 | 5 failures → next 503 at once, bank not called | `DepositScenariosTest.scenario7_circuitBreakerOpens` (+ `scenario7b_onlyRealFailuresCount`) |
| 8 | Invalid input → 400 HARD, one error per field | `DepositScenariosTest.Scenario8` (4 tests) + `DepositRequestValidatorTest` |
| 9 | Missing Idempotency-Key → 400 | `DepositScenariosTest.Scenario9` |
| 10 | GET unknown ref → 404 | `DepositScenariosTest.Scenario10` |
| 11 | No full account number in logs | `NoAccountNumberInLogsTest` |
| Bonus 1 | Read retried once; create never retried | `BankConnectorRetryTest` |
| Bonus 2 | Breaker state on Actuator | `DepositScenariosTest.scenario7_circuitBreakerOpens` |
| Bonus 3 | Same key at the same time | `ConcurrentSameKeyTest` (6 parallel callers, repeated 5×) |
| — | POST and GET return the same response shape (`maskedSourceAccount` is `null` on GET) | `DepositScenariosTest.postAndGetHaveTheSameShape` |

The integration tests start the real app on a free port. The service reaches the fake bank over real HTTP, exactly as in production. To check claims like "create not called again", the tests read call counters on the fake bank (`FakeBankLedger`).

## Project layout

```
com.octabyte.fd
├── deposit
│   ├── api         DepositController, DepositRequestValidator, ApiExceptionHandler,
│   │               DepositRequestLoggingFilter, RequestLogContext, RequestValidationException,
│   │               ApiDtos (request/response/error shapes)
│   ├── service     DepositService (the algorithm), CreateDepositCommand, DepositResult, DepositStatus,
│   │               BankFailureException, DepositNotFoundException
│   ├── connector   BankConnector (breaker, retry, error mapping), BankHttpClient (@HttpExchange),
│   │               BankClientConfig (RestClient + timeouts), BankProperties, BankDtos, Bank* exceptions
│   ├── config      DepositProperties
│   └── support     TransactionRefGenerator, AccountMasker
└── fakebank        FakeBankController, FakeBankLedger, FakeBankDtos, FakeBankProperties:
                    no dependency on the deposit packages
```

All dependencies use constructor injection. There is no database.

---

## Bonus 3: two requests with the same key at exactly the same time

Both requests compute the same `transactionRef`. Both may ask the status API at the same moment, both get `NOT_FOUND`, and **both call create**. The service holds no lock, so it doesn't prevent that. The protection is the **bank's uniqueness check on `transactionRef`**: one create wins and opens the FD, and the other gets `409 DUPLICATE_TRANSACTION` and opens nothing. The service treats a 409 as "a twin got there first": it reads the status again and returns that result, so **both callers get the same FD number**. `ConcurrentSameKeyTest` fires 6 parallel requests with one key and asserts there is exactly one FD and the answers are identical.

Edge cases and what would change:

- **The winner is slow (amount 999).** The winner gets `202 PENDING` and the loser may already get `200 SUCCESS`. The results are consistent, just observed at different times.
- **If the bank did *not* enforce uniqueness,** the stateless design would no longer be safe. We would need to serialise requests per reference. A local `ConcurrentHashMap` lock isn't enough with more than one instance, so this needs shared state: a short-lived distributed lock (e.g. Redis `SET ref NX PX 30000`) or an idempotency table with a unique key on `ref`, claimed before calling the bank. Either one gives up the "stores nothing" property, so the real fix belongs in the bank contract.
- **Wasted calls.** Even today, both twins call the bank, which is harmless but wasteful. An in-process `ref → CompletableFuture` single-flight map would merge twins that land on the same instance without adding state that outlives the request.

## Assumptions and decisions

1. **"5 failed calls in a row" and the status check.** Each request makes two bank calls: status, then create. If a `404 NOT_FOUND` from the status check counted as a success, it would sit between every failed create, and five bank-down requests would never open the breaker. So a not-found status read is **ignored** by the breaker: it says nothing about the bank's health either way. Successful reads, including those that find a FAILED transaction, still count as successes, and `scenario7b` checks that a healthy call does break the run of failures.
2. **Create errors are classified by what the bank could have done:**
   - **Could not connect** (refused, connect timeout): the request never left the service, so the answer is `503 SOFT`.
   - **Read timeout or connection dropped mid-call:** the FD may exist, so the answer is `202 PENDING`. The service never reports FAILED for an unknown outcome.
3. **A status-read timeout during POST returns `503 SOFT`, not PENDING.** The service learned nothing and created nothing, so the honest answer is "try again". A retry with the same key is safe.
4. **A `404` from the bank without `{"code":"NOT_FOUND"}`** (e.g. a wrong base URL returning an HTML 404) is treated as a bank error, **never** as "not found". Otherwise a misconfiguration could lead the service to create blindly. The same strictness applies to `409` and to responses whose `transactionRef` doesn't match the request.
5. **`maskedSourceAccount` is `null` on `GET /v1/deposits/{ref}`.** The bank's status API doesn't return the account, and the service stores nothing. On POST (including replays), it is masked from the request.
6. **Same key, different body:** the service returns the original result for that key. Detecting the mismatch would need stored request fingerprints, which the stateless rule excludes. Callers should treat the key as bound to one payload.
7. **Header rules:**
   - `X-Client-Id` may contain only letters, digits, `.`, `_` and `-` (1–64 characters). A `:` would make `("a:b","c")` and `("a","b:c")` produce the same reference.
   - `Idempotency-Key` must be 1–128 visible ASCII characters.
8. **Amount:**
   - It is read as a `BigDecimal`. `25000.5` is rejected rather than silently truncated, and `25000.00` is accepted.
   - JSON strings such as `"25000"` are rejected, because Jackson's scalar coercion is turned off.
   - The upper bound is `Long.MAX_VALUE`.
9. **UUID version:** the reference uses version 3 (`UUID.nameUUIDFromBytes`), which the brief allows. Anyone can recompute it with one JDK call. Since the 4 version bits and 2 variant bits fall inside the 18 hex characters, the reference carries 66 random bits.
10. **A malformed reference on GET** (not `FD` + 18 lowercase hex characters) returns `404` without calling the bank.
11. **FAILED is final.** `200 FAILED` is a successful bank answer and doesn't count against the circuit breaker. A retry with the same key returns the same FAILED result; a new attempt needs a new key.
12. **The fake bank runs in the same app** for convenience. `bank.base-url` defaults to `localhost:${server.port}`. Pointing it at a real bank is a configuration change.
13. **Retry and circuit breaker order.** The status-read retry wraps the circuit breaker, so each attempt is recorded. A request whose status read fails to connect twice counts as two failed bank calls. This matches "failed bank calls in a row" and only applies when the bank can't be reached at all. Putting the breaker outside the retry would count one request once instead; both are reasonable.

## What I would add for production

- Security: mTLS or OAuth to the bank, and authentication of `X-Client-Id` rather than trusting a header.
- Metrics: Micrometer timers per outcome and alerts on breaker transitions. Resilience4j already publishes its metrics through Actuator.
- Reconciliation: a scheduled job that re-checks references left PENDING, for callers that never retry.
- A bulkhead or concurrency limit on bank calls, so a slow bank can't use up all the request threads.
- Structured JSON logs with a correlation id.
