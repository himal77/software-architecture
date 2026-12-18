package com.tradewind.ch04;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Provider-side verification of a consumer-driven contract. The contract lists ONLY the fields (and
 * JSON types) the consumer actually reads. Consequences, which are the whole point:
 * extra fields in the response are fine (non-breaking: additive change), while a missing, renamed or
 * re-typed field is a violation (breaking). A real project would use Pact; this is the same idea in 40 lines.
 */
public final class ContractChecker {

    private ContractChecker() {
    }

    /** @return human-readable violations; empty means the provider still honours the contract. */
    public static List<String> verify(JsonNode expectedShape, JsonNode actualBody) {
        List<String> violations = new ArrayList<>();
        compare("$", expectedShape, actualBody, violations);
        return violations;
    }

    private static void compare(String path, JsonNode expected, JsonNode actual, List<String> out) {
        for (Map.Entry<String, JsonNode> field : expected.properties()) {
            String p = path + "." + field.getKey();
            JsonNode actualField = actual.get(field.getKey());
            if (actualField == null || actualField.isMissingNode()) {
                out.add(p + " is missing");
            } else if (field.getValue().isObject()) {
                compare(p, field.getValue(), actualField, out);
            } else if (!typeOf(actualField).equals(field.getValue().asText())) {
                out.add(p + " should be " + field.getValue().asText() + " but was " + typeOf(actualField));
            }
        }
    }

    private static String typeOf(JsonNode n) {
        if (n.isTextual()) return "string";
        if (n.isNumber()) return "number";
        if (n.isBoolean()) return "boolean";
        if (n.isArray()) return "array";
        if (n.isObject()) return "object";
        return "null";
    }
}
