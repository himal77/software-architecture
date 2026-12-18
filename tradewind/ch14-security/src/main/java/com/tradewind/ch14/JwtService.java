package com.tradewind.ch14;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * HS256 JWT issue/verify built straight on JCA so every check is visible.
 *
 * The algorithm is fixed by SERVER configuration, never read from the token. Trusting the header's
 * "alg" is what enabled the {@code none} and RS256-public-key-as-HMAC-secret attacks: the attacker
 * chooses how his own token is verified.
 */
public final class JwtService {
    static final String ALG = "HS256";

    private final KeyRing keys;
    private final Clock clock;
    private final String issuer;
    private final String audience;
    private final Duration skew;
    private final Duration ttl;

    public JwtService(KeyRing keys, Clock clock, String issuer, String audience, Duration skew, Duration ttl) {
        this.keys = keys;
        this.clock = clock;
        this.issuer = issuer;
        this.audience = audience;
        this.skew = skew;   // bounded: distributed clocks drift, but unbounded leeway makes exp meaningless
        this.ttl = ttl;     // short-lived access tokens limit the damage of a leak, since JWTs can't be recalled
    }

    public String issue(String subject, Set<String> scopes, Set<String> roles) {
        Instant now = clock.instant();
        var header = new LinkedHashMap<String, Object>();
        header.put("alg", ALG);
        header.put("typ", "JWT");
        header.put("kid", keys.activeKid());
        var payload = new LinkedHashMap<String, Object>();
        payload.put("iss", issuer);
        payload.put("sub", subject);
        payload.put("aud", audience);
        payload.put("iat", now.getEpochSecond());
        payload.put("nbf", now.getEpochSecond());
        payload.put("exp", now.plus(ttl).getEpochSecond());
        payload.put("scope", String.join(" ", new TreeSet<>(scopes)));
        payload.put("roles", String.join(" ", new TreeSet<>(roles)));
        String signingInput = b64(MiniJson.write(header)) + "." + b64(MiniJson.write(payload));
        byte[] sig = hmac(keys.find(keys.activeKid()).orElseThrow(), signingInput);
        return signingInput + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
    }

    public Claims verify(String token) {
        String[] parts = token.split("\\.", -1);
        // "alg":"none" tokens end in an empty signature part; requiring exactly 3 non-empty parts kills them early,
        // but the alg check below is the real defence.
        if (parts.length != 3 || parts[2].isEmpty()) throw new JwtException("malformed token");

        Map<String, Object> header;
        try {
            header = MiniJson.parse(new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            throw new JwtException("malformed header");
        }
        if (!ALG.equals(header.get("alg"))) throw new JwtException("unexpected algorithm");

        // Unknown or retired kid fails here, so retiring a key invalidates its tokens.
        var kid = header.get("kid") instanceof String k ? k : null;
        var key = kid == null ? null : keys.find(kid).orElse(null);
        if (key == null) throw new JwtException("unknown key id");

        byte[] expected = hmac(key, parts[0] + "." + parts[1]);
        byte[] actual;
        try {
            actual = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            throw new JwtException("malformed signature");
        }
        // MessageDigest.isEqual is constant-time; Arrays.equals returns at the first differing byte and leaks
        // how much of a forged MAC was correct.
        if (!MessageDigest.isEqual(expected, actual)) throw new JwtException("bad signature");

        // Only after the signature is verified do we trust (even parse) the payload.
        Map<String, Object> p;
        try {
            p = MiniJson.parse(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            throw new JwtException("malformed payload");
        }
        Instant now = clock.instant();
        Instant exp = instant(p, "exp");   // exp is mandatory: a token that never expires is a permanent credential
        Instant nbf = p.containsKey("nbf") ? instant(p, "nbf") : null;
        if (now.isAfter(exp.plus(skew))) throw new JwtException("token expired");
        if (nbf != null && now.plus(skew).isBefore(nbf)) throw new JwtException("token not yet valid");
        if (!issuer.equals(p.get("iss"))) throw new JwtException("wrong issuer");
        // aud stops a token minted for another service (e.g. the reporting API) being replayed against this one.
        if (!audience.equals(p.get("aud"))) throw new JwtException("wrong audience");
        if (!(p.get("sub") instanceof String sub) || sub.isBlank()) throw new JwtException("missing subject");

        return new Claims(sub, issuer, audience,
                p.containsKey("iat") ? instant(p, "iat") : null, nbf, exp,
                split(p.get("scope")), split(p.get("roles")));
    }

    private static Instant instant(Map<String, Object> p, String name) {
        if (!(p.get(name) instanceof Long l)) throw new JwtException("missing or invalid " + name);
        return Instant.ofEpochSecond(l);
    }

    private static Set<String> split(Object v) {
        if (!(v instanceof String s) || s.isBlank()) return Set.of();
        return Set.copyOf(Arrays.asList(s.trim().split("\\s+")));
    }

    static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] hmac(SecretKeySpec key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(data.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
