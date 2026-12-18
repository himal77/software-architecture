# Chapter 4 — Worked Examples

Everything here exists, with tests, in the chapter project (`tradewind/ch04-api-design`).

## Example 1 — A POST you can safely retry

A mobile client sends an order, the response is lost on a bad network, the client retries. Without protection that is
two orders.

```java
// OrderService.place: the whole check-then-act runs inside ONE atomic map operation
Stored stored = idempotencyStore.compute(ownerId + ":" + idempotencyKey, (k, existing) -> {
    if (existing != null && existing.storedAt().plus(IDEMPOTENCY_TTL).isAfter(now)) {
        if (!existing.request().equals(request)) throw new IdempotencyConflictException(idempotencyKey);
        replayed[0] = true;
        return existing;                       // same key + same body: hand back the original
    }
    Order order = ...; repository.save(order); eventSink.accept(CloudEvent.orderPlaced(order, eventIds));
    return new Stored(request, order, now);
});
```

```
POST /v1/orders  Idempotency-Key: k1  {...}   -> 201 {id: 0001}
POST /v1/orders  Idempotency-Key: k1  {...}   -> 201 {id: 0001}  Idempotent-Replayed: true
POST /v1/orders  Idempotency-Key: k1  {qty changed} -> 422 problem+json  (client bug, not a retry)
```

**Lesson.** GET, PUT and DELETE are idempotent by definition; POST and PATCH are not, so the API adds the property
explicitly. Three details separate a demo from a real implementation: (1) the key is scoped per user, otherwise user B
sending A's key would be handed A's order, which is an authorization leak; (2) the lookup and the insert must be one
atomic step (the test fires 16 threads released by a latch and gets exactly one order); (3) the same key with a
different body is an error, never a silent replay. Entries expire (24 h) so the store cannot grow forever.

## Example 2 — Offset pagination duplicates rows, cursors do not

```java
// naive: page 2 = skip 4, take 4 (newest first)
bySeq.descendingMap().values().stream().filter(owner).skip(offset).limit(limit)

// keyset: page 2 = "everything older than the last row you saw"
bySeq.headMap(beforeSeq, false).descendingMap()      // WHERE seq < :cursor ORDER BY seq DESC LIMIT n
```

```
10 orders, page size 4.          client reads page 1 (rows 10,9,8,7)
a new order (11) is inserted ->  offset 4 now starts at row 7 again: DUPLICATE
                                 cursor "seq < 7" starts at row 6:   exactly right
```

**Lesson.** An offset is a position counted from the head, and in a live feed the head moves. A cursor is a *value*
("older than seq 7"), so inserts at the head cannot shift it. Cursors are also cheaper in SQL (an index seek instead of
scanning and discarding `OFFSET` rows). The cost: no "jump to page 50". The cursor is opaque and versioned
(`base64("c1:7")`) so you can later change what is inside without a breaking change, and the owner filter is applied on
every request, so a forged cursor cannot expose another user's rows. Fetching `limit + 1` rows tells you whether a next
page exists without a `COUNT(*)`.

## Example 3 — Errors as RFC 7807 problem details

```java
ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
p.setType(URI.create("https://api.tradewind.example/problems/idempotency-key-reuse"));
```

```json
{ "type": "https://api.tradewind.example/problems/idempotency-key-reuse",
  "title": "Idempotency key reused", "status": 422,
  "detail": "Idempotency-Key 'k1' was already used with a different request body" }
```

**Lesson.** The wrong pattern from the Day 15 notes is `200 OK` with `{"error": ...}` inside: every client, proxy and
monitoring dashboard thinks the call succeeded. Use the status code for the class of problem (400 malformed, 401
unauthenticated, 404 missing, 422 semantically invalid, 409 state conflict) and a stable `type` URI as the
machine-readable discriminator. Changing the error format is itself a breaking change, so define it once, early. The
catch-all handler returns a generic 500: a stack trace in a response is a gift to an attacker. (A real lesson from
building this module: that catch-all also hides *your* mistakes during development. Log the exception server-side.)

## Example 4 — BOLA: why the answer is 404, not 403

```java
public Order get(String ownerId, UUID id) {
    return repository.findById(id)
            .filter(o -> o.ownerId().equals(ownerId))          // ownership check on EVERY object access
            .orElseThrow(() -> new OrderNotFoundException(id)); // "not yours" == "not there"
}
```

```
GET /v1/orders/<alice's id>        as mallory -> 404 {...Order <id> was not found}
GET /v1/orders/<random uuid>       as mallory -> 404 {...Order <id> was not found}   identical shape
```

**Lesson.** BOLA (Broken Object Level Authorization) is the #1 OWASP API risk: the endpoint authenticates the caller
but never asks *does this caller own this object?* The identity comes from the trusted gateway header, never from the
path (a path parameter is untrusted input). Whether to answer 403 or 404 is a trade-off: 403 is the semantically
precise status, but it confirms the object exists, which helps an attacker enumerate ids and is itself an information
leak for order or account data. For resources whose existence is sensitive, 404 is the safer default. Pair it with
unguessable ids (UUIDs, never `1,2,3...`) as defence in depth, not as a substitute for the ownership check.

## Example 5 — Webhook signature: HMAC over `timestamp.body`

```java
// signer
String header = "t=" + t + ",v1=" + hex(hmac(secret, t + "." + body));

// verifier
byte[] expected = hmac(secret, t + "." + body);
if (!MessageDigest.isEqual(expected, provided)) return BAD_SIGNATURE;       // constant time
if (Math.abs(now - t) > tolerance.getSeconds()) return TIMESTAMP_OUT_OF_WINDOW; // replay window
```

| Attack | Result |
|---|---|
| Edit one byte of the body | `BAD_SIGNATURE` |
| Replay a captured request 1 hour later | `TIMESTAMP_OUT_OF_WINDOW` (signature is still valid!) |
| Capture, change `t=` to "now" | `BAD_SIGNATURE` (t is inside the signed material) |
| Sender clock an hour ahead | `TIMESTAMP_OUT_OF_WINDOW` (hence `abs`) |

**Lesson.** The HMAC proves *origin* (only someone with the shared secret can produce it) and *integrity* (any body
change changes it). It does not prove *freshness*: a captured, valid request replays forever. That is why the timestamp is
part of what is signed, and why the receiver enforces a window. Compare MACs with a constant-time function: `equals`
exits at the first differing byte and the timing difference lets an attacker recover a valid MAC byte by byte. And a
webhook is an outbound HTTP POST to the partner's URL, not a persistent connection like a WebSocket; delivery is retried
with backoff (in production from a durable queue), so receivers must be idempotent too.

## Example 6 — Evolving the contract: add is free, remove is breaking

```json
{ "response": { "status": 201,
  "body": { "id": "string", "symbol": "string", "quantity": "number",
            "limitPrice": "string", "status": "string" } } }
```

```java
ContractChecker.verify(shape, evolvedWithExtraField)   // []                                  -> fine
ContractChecker.verify(shape, withoutLimitPrice)       // ["$.limitPrice is missing"]         -> deploy blocked
ContractChecker.verify(shape, quantityRenamed)         // ["$.quantity is missing"]           -> deploy blocked
ContractChecker.verify(shape, limitPriceAsNumber)      // ["$.limitPrice should be string but was number"]
```

**Lesson.** This is the Day 19 story in code: the provider renames a field, its own updated tests pass, and the consumer
breaks in production. The contract is written by the *consumer* and lists only what it actually reads, so the provider
sees the exact union of real expectations; extra fields never matter, which is precisely the "non-breaking" rule
(adding an optional field = safe; removing, renaming, re-typing, or making optional required = breaking). To rename
safely use expand-contract: publish both fields, give consumers notice, remove the old one last. Pact does this at scale
with a broker and `can-i-deploy`. The same rules apply to the CloudEvent `data` payload on the event side.

## Example 7 — A CloudEvent and an idempotent consumer

```java
new CloudEvent("1.0", "evt-1", "/tradewind/order-api", "com.tradewind.order.placed",
               createdAt.toString(), "application/json",
               Map.of("orderId", ..., "symbol", "BTC/EUR", "side", "BUY", "quantity", 2, ...));

consumer.accept(e); consumer.accept(e);   // broker redelivery -> processed once (dedup on source|id)
```

**Lesson.** A shared envelope (`id`, `source`, `type`, `time`, `data`) gives every topic one parser, one logging
pattern and one dedup strategy. `id` exists for deduplication: brokers deliver at least once, so duplicates are normal.
The event is "fat" (symbol, side, quantity) so notification and analytics consumers never call back into the order
service (event-carried state transfer); only a niche consumer with unusual needs should make a follow-up call. The
placement path publishes exactly one event even when the HTTP request is replayed.
