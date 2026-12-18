package com.tradewind.ch14;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * A threat model as DATA: each threat names a component, a STRIDE category, a mitigation and the test
 * that proves the mitigation ("Class#method"). A threat without a proving test is a wish, so the unit
 * tests resolve every reference by reflection and fail when one dangles.
 */
public final class ThreatModel {
    public enum Stride { SPOOFING, TAMPERING, REPUDIATION, INFORMATION_DISCLOSURE, DENIAL_OF_SERVICE, ELEVATION_OF_PRIVILEGE }

    public record Threat(String component, Stride category, String description, String mitigation, String provingTest) {
        public Threat {
            for (String f : new String[]{component, description, mitigation, provingTest})
                if (f == null || f.isBlank()) throw new IllegalArgumentException("every threat needs all fields");
            if (!provingTest.matches("[A-Za-z0-9_.]+#[A-Za-z0-9_]+")) throw new IllegalArgumentException("provingTest must be Class#method");
        }
    }

    private final List<Threat> threats = new ArrayList<>();

    public ThreatModel add(Threat t) { threats.add(t); return this; }

    public List<Threat> threats() { return List.copyOf(threats); }

    public List<Threat> forComponent(String component) {
        return threats.stream().filter(t -> t.component().equals(component)).toList();
    }

    public Set<String> components() {
        return threats.stream().map(Threat::component).collect(Collectors.toCollection(TreeSet::new));
    }

    /** STRIDE categories nobody has thought about for this component: the gaps to discuss in the review. */
    public Set<Stride> uncovered(String component) {
        var missing = EnumSet.allOf(Stride.class);
        forComponent(component).forEach(t -> missing.remove(t.category()));
        return missing;
    }

    public static ThreatModel tradewind() {
        return new ThreatModel()
            .add(new Threat("Auth API", Stride.SPOOFING, "Attacker forges a JWT with alg=none",
                "Algorithm fixed server-side; none rejected", "JwtServiceTest#algNoneIsRejected"))
            .add(new Threat("Auth API", Stride.TAMPERING, "Attacker edits token claims (role=ADMIN) keeping the old signature",
                "HMAC over header.payload verified before claims are trusted", "JwtServiceTest#tamperedPayloadIsRejected"))
            .add(new Threat("Auth API", Stride.DENIAL_OF_SERVICE, "Credential stuffing floods the login endpoint",
                "Per-key exponential lockout", "LoginThrottleTest#locksAfterRepeatedFailuresAndBacksOff"))
            .add(new Threat("Auth API", Stride.INFORMATION_DISCLOSURE, "Stolen user table is cracked offline",
                "Per-user salt, PBKDF2 with a stored, upgradable work factor", "PasswordHasherTest#sameWordDifferentSaltDifferentHash"))
            .add(new Threat("Order API", Stride.ELEVATION_OF_PRIVILEGE, "User A reads user B's order by guessing the id (BOLA)",
                "Ownership check on every object access", "AccessPolicyTest#userCannotReadAnotherUsersOrder"))
            .add(new Threat("Order API", Stride.SPOOFING, "Token minted for another service is replayed here",
                "aud and iss are verified", "JwtServiceTest#wrongAudienceIsRejected"))
            .add(new Threat("Order API", Stride.ELEVATION_OF_PRIVILEGE, "Support role is used to place trades for a customer",
                "Write scope requires account ownership; roles are not a superset", "AccessPolicyTest#supportCanReadButNotTrade"))
            .add(new Threat("Audit Store", Stride.REPUDIATION, "Operator edits history to deny an action",
                "Hash-chained entries; head hash anchored externally", "AuditLogTest#editingAnEntryIsDetected"))
            .add(new Threat("Audit Store", Stride.TAMPERING, "Entry deleted from the middle of the log",
                "Chain link breaks on deletion", "AuditLogTest#deletingAnEntryIsDetected"))
            .add(new Threat("Key Management", Stride.INFORMATION_DISCLOSURE, "Signing key leaks",
                "Rotation by kid; retiring the old key invalidates tokens signed with it", "JwtServiceTest#retiredKeyNoLongerVerifies"));
    }
}
