# Chapter 14 — Worked Examples

Everything here exists, with tests, in the chapter project (`tradewind/ch14-security`).

## Example 1 — The server decides the algorithm, not the token

```java
// JwtService.verify
Map<String, Object> header = MiniJson.parse(decode(parts[0]));
if (!ALG.equals(header.get("alg"))) throw new JwtException("unexpected algorithm");
```

A JWT header says how the token should be verified, and the header is written by whoever built the token. Two
famous attacks follow from believing it:

- `{"alg":"none"}`: the spec defines an unsecured JWT with an empty signature. A library that honours it accepts a
  token anyone can write.
- Algorithm confusion: the server expects RS256 (public-key signature), the attacker sends `alg: HS256` and signs
  with the server's *public* key as if it were an HMAC secret. A library that picks the verifier from the header
  verifies it successfully.

Test: `JwtServiceTest#algNoneIsRejected` and `algorithmDifferentFromServerExpectationIsRejectedEvenWithValidMac`.
The second one signs with a real key and still fails, proving the algorithm check stands on its own.

**Lesson:** never let untrusted input choose the security mechanism. Pin the algorithm (and key) in server configuration.

## Example 2 — Verify the signature before you trust a single claim

```java
byte[] expected = hmac(key, parts[0] + "." + parts[1]);
if (!MessageDigest.isEqual(expected, actual)) throw new JwtException("bad signature");
// only now parse the payload, then check exp / nbf / iss / aud
```

Changing `"roles":""` to `"roles":"ADMIN"` while keeping the old signature changes the signed bytes, so the HMAC no
longer matches (`tamperedPayloadIsRejected`). Two details matter:

- `MessageDigest.isEqual` is constant-time. `Arrays.equals` stops at the first differing byte, so response time can
  reveal how many leading bytes of a forged MAC were right.
- Claims are checked after the signature, and they are all checked: `exp` (mandatory), `nbf`, `iss` and `aud`. The
  audience check is what stops a token issued for the reporting API from working on the order API
  (`wrongAudienceIsRejected`).

**Lesson:** a signature proves integrity, not intent. A validly signed token for the wrong audience, issuer or time
is still the wrong token.

## Example 3 — Time is an input: Clock, skew and expiry

```java
if (now.isAfter(exp.plus(skew))) throw new JwtException("token expired");
if (nbf != null && now.plus(skew).isBefore(nbf)) throw new JwtException("token not yet valid");
```

The `Clock` is injected, so the tests advance time by 15 minutes and 31 seconds instead of sleeping. Skew is a small,
bounded leeway (30 s here) because servers' clocks drift. It is bounded because an unbounded leeway makes `exp`
meaningless. Short lifetimes (15 min) are the real mitigation for the fact that a self-contained JWT cannot be
recalled: when it leaks, it is valid until it expires, so you keep that window small and use refresh tokens that
*can* be revoked server-side.

**Lesson:** inject the clock (testability) and keep access tokens short-lived (blast radius).

## Example 4 — Rotating keys without logging everyone out

```java
ring.add("k2", secret); ring.activate("k2");   // new tokens are signed with k2
jwt.verify(oldToken);                          // k1 still verifies: no mass logout
ring.retire("k1");                             // later, after the longest token lifetime
jwt.verify(oldToken);                          // now fails: "unknown key id"
```

Each token names its key in the `kid` header. Rotation is a two-step process: *activate* the new key for signing,
and only after every token signed with the old key has expired *retire* it. If the old key leaked, retirement is also
the emergency switch: everything it ever signed becomes invalid at once (`retiredKeyNoLongerVerifies`). Note that the
`kid` is a lookup hint into a trusted key set, never a path or URL the server fetches blindly.

**Lesson:** design key management for rotation from day one; a key you cannot rotate is a key you cannot revoke.

## Example 5 — Authentication is not authorization: BOLA

```java
if (!p.scopes().contains("orders:read")) return deny("missing scope orders:read");   // RBAC / scopes
if (p.userId().equals(order.ownerId())) return allow("owner");                         // ownership (ABAC-style)
if (p.roles().contains("SUPPORT")) return allow("support role");                       // explicit exception
return deny("not the owner");                                                          // default deny
```

Alice has a perfectly valid token with the `orders:read` scope. `GET /orders/ord-77` where `ord-77` belongs to Bob must
still fail: that is Broken Object Level Authorization (OWASP API Top 10 number one), and random UUIDs do not fix it,
they only make ids harder to guess. Scopes answer "what kind of thing may this client do", ownership answers "to
*this* object". `supportCanReadButNotTrade` shows roles are not a ladder: support can read customer orders but cannot
place trades on their behalf.

**Lesson:** check the object on every request, on the server, using the identity from the verified token and never one
sent by the client. Default to deny.

## Example 6 — A tamper-evident audit trail and a threat model with proof

```java
hash = SHA256(len+seq, len+time, len+actor, len+action, len+detail, len+previousHash)
log.rawStorage().remove(2);     // attacker deletes an entry
log.verify();                   // false: entry 3's prevHash no longer matches
```

Each entry hashes the previous one, so any edit or deletion breaks every later link (`editingAnEntryIsDetected`,
`deletingAnEntryIsDetected`). The chain cannot see the *last* entry being truncated; only an externally stored head
hash can (`truncatingTheTailNeedsTheAnchoredHeadToBeSeen`). It detects tampering, it does not prevent it, which is the
honest claim to make in a security review.

`ThreatModel.tradewind()` lists STRIDE threats per component, each with a mitigation and the `Class#method` of the
test that proves it. A test resolves each reference by reflection, so renaming a test without updating the model
fails the build. `uncovered("Auth API")` reports which STRIDE letters nobody has considered yet: that gap list is what
a threat-modelling meeting should discuss.

**Lesson:** a mitigation without a test is a hope; a threat model that is code stays current.
