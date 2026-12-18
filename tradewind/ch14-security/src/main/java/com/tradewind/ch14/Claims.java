package com.tradewind.ch14;

import java.time.Instant;
import java.util.Set;

public record Claims(String subject, String issuer, String audience, Instant issuedAt,
                     Instant notBefore, Instant expiresAt, Set<String> scopes, Set<String> roles) {
    public Claims {
        scopes = Set.copyOf(scopes);
        roles = Set.copyOf(roles);
    }
}
