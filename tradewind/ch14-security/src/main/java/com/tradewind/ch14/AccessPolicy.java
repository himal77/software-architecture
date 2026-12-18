package com.tradewind.ch14;

import java.util.Set;

/**
 * Authorization, evaluated AFTER authentication and separate from it.
 * Layer 1 (RBAC/scopes): may this kind of caller perform this kind of action at all?
 * Layer 2 (ABAC-style ownership): may it do so to THIS object? Layer 2 is what stops BOLA/IDOR;
 * a valid token with the "orders:read" scope must not be a key to every order in the system.
 * Default is deny.
 */
public final class AccessPolicy {
    public record Principal(String userId, Set<String> roles, Set<String> scopes) {
        public Principal {
            roles = Set.copyOf(roles);
            scopes = Set.copyOf(scopes);
        }
        public static Principal from(Claims c) { return new Principal(c.subject(), c.roles(), c.scopes()); }
    }

    public record OrderRef(String orderId, String ownerId) {}

    public record Decision(boolean allowed, String reason) {
        static Decision allow(String why) { return new Decision(true, why); }
        static Decision deny(String why) { return new Decision(false, why); }
    }

    public Decision canReadOrder(Principal p, OrderRef order) {
        if (!p.scopes().contains("orders:read")) return Decision.deny("missing scope orders:read");
        if (p.userId().equals(order.ownerId())) return Decision.allow("owner");
        // Cross-tenant access is an explicit, role-gated exception (support staff), never the default.
        if (p.roles().contains("SUPPORT")) return Decision.allow("support role");
        return Decision.deny("not the owner");
    }

    public Decision canPlaceOrder(Principal p, String accountOwnerId) {
        if (!p.scopes().contains("orders:write")) return Decision.deny("missing scope orders:write");
        // Support may read but never trade on a customer's behalf: roles are not a superset of each other.
        if (!p.userId().equals(accountOwnerId)) return Decision.deny("not the account owner");
        return Decision.allow("owner");
    }

    public Decision canManageUsers(Principal p) {
        return p.roles().contains("ADMIN") ? Decision.allow("admin") : Decision.deny("admin role required");
    }
}
