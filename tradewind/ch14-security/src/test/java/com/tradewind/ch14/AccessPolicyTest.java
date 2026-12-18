package com.tradewind.ch14;

import com.tradewind.ch14.AccessPolicy.OrderRef;
import com.tradewind.ch14.AccessPolicy.Principal;
import com.tradewind.ch14.TestSupport.MutableClock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Set;

import static com.tradewind.ch14.TestSupport.*;
import static org.assertj.core.api.Assertions.assertThat;

class AccessPolicyTest {
    final AccessPolicy policy = new AccessPolicy();
    final OrderRef bobsOrder = new OrderRef("ord-77", "bob");

    @Test
    void ownerCanReadOwnOrder() {
        var alice = new Principal("alice", Set.of("TRADER"), Set.of("orders:read"));
        assertThat(policy.canReadOrder(alice, new OrderRef("ord-1", "alice")).allowed()).isTrue();
    }

    @Test
    void userCannotReadAnotherUsersOrder() {
        // Alice is fully authenticated and holds the right scope; scope alone must not open Bob's data (BOLA).
        var alice = new Principal("alice", Set.of("TRADER"), Set.of("orders:read"));
        var d = policy.canReadOrder(alice, bobsOrder);
        assertThat(d.allowed()).isFalse();
        assertThat(d.reason()).isEqualTo("not the owner");
    }

    @Test
    void missingScopeDeniesEvenTheOwner() {
        var alice = new Principal("alice", Set.of("TRADER"), Set.of("profile:read"));
        assertThat(policy.canReadOrder(alice, new OrderRef("ord-1", "alice")).allowed()).isFalse();
    }

    @Test
    void supportCanReadButNotTrade() {
        var support = new Principal("sam", Set.of("SUPPORT"), Set.of("orders:read", "orders:write"));
        assertThat(policy.canReadOrder(support, bobsOrder).allowed()).isTrue();
        assertThat(policy.canPlaceOrder(support, "bob").allowed()).isFalse();
    }

    @Test
    void adminRoleIsRequiredForUserManagement() {
        assertThat(policy.canManageUsers(new Principal("a", Set.of("ADMIN"), Set.of())).allowed()).isTrue();
        assertThat(policy.canManageUsers(new Principal("a", Set.of("TRADER"), Set.of("users:manage"))).allowed()).isFalse();
    }

    @Test
    void principalIsBuiltFromVerifiedTokenClaimsNotFromRequestInput() {
        var clock = new MutableClock(T0);
        var ring = new KeyRing();
        ring.add("k1", secret('a'));
        ring.activate("k1");
        var jwt = new JwtService(ring, clock, "tradewind-auth", "tradewind-orders", Duration.ofSeconds(30), Duration.ofMinutes(5));

        var alice = Principal.from(jwt.verify(jwt.issue("alice", Set.of("orders:read"), Set.of("TRADER"))));
        assertThat(policy.canReadOrder(alice, bobsOrder).allowed()).isFalse();
        assertThat(policy.canReadOrder(alice, new OrderRef("ord-2", "alice")).allowed()).isTrue();
    }
}
