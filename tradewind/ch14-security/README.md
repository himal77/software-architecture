# Chapter 14 Project — Tradewind's Security Layer

**Platform feature:** the security layer of *Tradewind*: token verification, password storage, authorization, audit trail, login protection and a threat model.
**Concepts verified:** JWT pitfalls (alg confusion, expiry, audience), key rotation, password hashing with an upgradable work factor, RBAC plus ownership checks (BOLA), tamper-evident audit logging, brute-force throttling, STRIDE threat modelling.

## What you build

| Class | Concept it proves |
|---|---|
| `JwtService` | HS256 from scratch on JCA. The server fixes the algorithm (`alg:none` and other algorithms are rejected), signature is checked in constant time before claims are trusted, `exp`/`nbf`/`iss`/`aud` are enforced against an injected `Clock` with bounded skew. |
| `KeyRing` | Rotation by `kid`: the old key verifies until retired, then its tokens die. Short keys are refused. |
| `Claims`, `JwtException` | Verified output type; failures carry a reason for logs, not for the caller. |
| `PasswordHasher` | PBKDF2-HMAC-SHA256, per-user salt, iteration count stored in the record, `needsRehash` for work-factor upgrades. |
| `AccessPolicy` | Authentication is not authorization: scopes/roles (RBAC) plus an ownership rule (ABAC-style) that stops BOLA; default deny; support can read but not trade. |
| `AuditLog` | Hash chain: editing or deleting a past entry is detected; tail truncation needs an externally anchored head hash. |
| `LoginThrottle` | Exponential lockout with a cap and a decay window against credential stuffing, without permanent lockout DoS. |
| `ThreatModel` | STRIDE threats per component as data, each pointing at the test that proves its mitigation; a test resolves those references by reflection. |
| `MiniJson` | Strict flat-JSON parser (rejects duplicate keys); exists only because the JDK has no JSON parser. |

## Run it

```bash
cd tradewind
mvn -f ch14-security/pom.xml test
```

Expected: `Tests run: 42, Failures: 0` and `BUILD SUCCESS`. Only the JDK, JUnit and AssertJ are used; no network, no Docker, no sleeps.

## Exercises (change the code, watch a test go red, then green)

1. **Reintroduce the classic bug.** In `JwtService.verify`, delete the `ALG.equals(...)` check. Which tests fail? Notice that `alg=none` with a junk signature is now caught by the signature check instead; explain why trusting the header is still wrong.
2. **Leak with a timing bug.** Replace `MessageDigest.isEqual` with `Arrays.equals`. All tests stay green. Why can a unit test not catch this, and what kind of review or tooling would?
3. **Raise the work factor.** Build a `PasswordHasher(10_000, ...)`, verify a hash created with 1,000 iterations, then write the login routine (verify, then rehash if `needsRehash`) as a test.
4. **Close the BOLA hole on purpose, then reopen it.** In `AccessPolicy.canReadOrder` remove the ownership line so any holder of `orders:read` passes. Which test goes red? Then add a new rule: premium analysts may read orders of their own desk only (add a `desk` attribute) and test both sides.

## Where this connects later

Chapter 15's matching engine would sit behind this layer (the gateway verifies the token and checks `canPlaceOrder` before a command ever reaches the order queue). The `AuditLog` is the model for the immutable event logs of the capstone (Chapter 16), and `ThreatModel` is reused to review every other chapter's component.
