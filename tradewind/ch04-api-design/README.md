# Chapter 4 Project — The Public Order API

**Platform feature:** the public Order API of *Tradewind*: `POST /v1/orders`, `GET /v1/orders/{id}`, `GET /v1/orders`,
plus the signed webhook and CloudEvent that tell partners an order was placed.
**Concepts verified:** idempotent POST, cursor vs offset pagination, RFC 7807 errors, BOLA protection, versioning and
breaking-change detection (consumer-driven contracts), webhook HMAC with replay window, CloudEvents and idempotent consumers.

## Concepts verified

- A `POST` that clients may retry needs an `Idempotency-Key`; replay returns the original response, a reused key with a
  different body is a 422, concurrent duplicates still create one order.
- Cursor (keyset) pagination has no duplicates or gaps when rows are inserted mid-scan; offset pagination does.
- Every error is `application/problem+json`; unexpected errors never leak internals.
- BOLA: another user's order is a **404**, byte-for-byte the same as a non-existent order.
- Webhooks: HMAC-SHA256 over `timestamp.body`, constant-time compare, replay window, tamper and timestamp-edit rejected.
- CloudEvents envelope (`id` + `source` = dedup key) and an idempotent consumer.
- A consumer-driven contract file: adding a field passes; removing, renaming or re-typing one fails.

## What you build

| Class | Concept it proves |
|---|---|
| `OrderController` | Resource design: nouns, `/v1` URL versioning, 201 + `Location`, trusted `X-User-Id` set by the gateway, never from path/body. |
| `OrderRequest` / `OrderResponse` | Request type has no `ownerId`/`status` (no mass assignment); money as string; additive vs breaking changes. |
| `OrderService` | Atomic idempotency (`compute` per owner-scoped key, 24h TTL), BOLA guard, limit+1 fetch for `nextCursor`. |
| `OrderRepository` | Keyset page (`seq < cursor`) next to a deliberately naive offset page, so a test can show the anomaly. |
| `PageCursor` / `Page` | Opaque, versioned cursor; invalid cursor is a client error, not a 500. |
| `ApiExceptionHandler` | RFC 7807 problem details; 404-not-403; 422 for key reuse; catch-all that leaks nothing. |
| `WebhookSigner` / `WebhookVerifier` | HMAC over timestamp + body; constant-time `MessageDigest.isEqual`; replay window both directions. |
| `CloudEvent` / `DedupingConsumer` | One envelope for all topics; at-least-once delivery + dedup on `source|id`. |
| `ContractChecker` | Provider-side check of a consumer's contract file (`src/test/resources/contracts/`). |
| `TradewindApiApplication` | Runnable Spring Boot wiring (not needed by the tests). |

## Run it

```bash
cd tradewind
mvn -f ch04-api-design/pom.xml test
```

Expected: `Tests run: 38, Failures: 0` and `BUILD SUCCESS` (CloudEventTest 4, IdempotencyTest 6, OrderApiTest 12,
PaginationTest 7, WebhookTest 9). No server, no Docker, no network at run time; clocks and ids are injected.
(Spring Boot 3.3.5 libraries are downloaded from your Maven mirror the first time.)

## Exercises (change the code, watch a test go red, then green)

1. **Offset vs cursor.** In `PaginationTest`, the offset test passes *because* it shows the bug. Change
   `OrderService.list` to use `pageByOffset(…)` and decode the cursor as an offset. Which test goes red first?
2. **Break constant-time and window.** In `WebhookVerifier` replace `MessageDigest.isEqual` with `Arrays.equals` (tests
   stay green: why can no unit test catch a timing leak?). Then remove `Math.abs` and see which test fails.
3. **Leak existence.** Change `ApiExceptionHandler` so `OrderNotFoundException` maps to 403. Which test fails, and what
   would an attacker learn from the difference?
4. **Rename a field.** Rename `OrderResponse.quantity` to `qty`. `OrderApiTest` fails on the contract. Now do the
   expand-contract version: keep `quantity` and add `qty`; the contract passes again. Then add `qty` to the contract
   and delete `quantity`: that is the "contract" step.

## Where this connects later

Chapter 5 shows how the order and its event are written atomically (transactional outbox) so the CloudEvent is never
lost or published for an order that was rolled back. Chapter 10 builds the saga and outbox patterns on the same
idempotency-key idea (derived keys such as `orderId:step`). Chapter 14 replaces the trusted `X-User-Id` header with real
JWT/OAuth2 validation at the gateway. The capstone (Chapter 16) wires this API to the other chapters' components.
