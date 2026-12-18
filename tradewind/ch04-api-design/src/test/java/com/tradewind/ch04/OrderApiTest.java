package com.tradewind.ch04;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tradewind.ch04.Fixtures.Env;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Drives the real controller + advice through MockMvc (no server, no Spring context needed: standalone setup
 * keeps the test fast and fully deterministic).
 */
class OrderApiTest {

    private static final String BODY = "{\"symbol\":\"BTC/EUR\",\"side\":\"BUY\",\"quantity\":2,\"limitPrice\":\"60000.50\"}";
    private static final MediaType PROBLEM = MediaType.APPLICATION_PROBLEM_JSON;
    private final ObjectMapper json = new ObjectMapper();

    private final Env env = new Env();
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new OrderController(env.service))
            .setControllerAdvice(new ApiExceptionHandler())
            .build();

    private MvcResult place(String user, String key, String body) throws Exception {
        var req = post("/v1/orders").contentType(MediaType.APPLICATION_JSON).content(body);
        if (user != null) req.header("X-User-Id", user);
        if (key != null) req.header("Idempotency-Key", key);
        return mvc.perform(req).andReturn();
    }

    @Test
    void createReturns201WithLocationAndPublicShape() throws Exception {
        mvc.perform(post("/v1/orders").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header("X-User-Id", "alice").header("Idempotency-Key", "k1"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/v1/orders/00000000-0000-0000-0000-000000000001"))
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.limitPrice").value("60000.5"))
                .andExpect(jsonPath("$.ownerId").doesNotExist()); // internal fields never leak
    }

    @Test
    void missingIdempotencyKeyIsA400ProblemJson() throws Exception {
        MvcResult r = place("alice", null, BODY);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(r.getResponse().getContentType()).startsWith(PROBLEM.toString());
        assertThat(env.repository.count()).isZero();
    }

    @Test
    void replayReturnsIdenticalStatusAndBodyAndOnlyOneOrderExists() throws Exception {
        MvcResult first = place("alice", "k1", BODY);
        MvcResult retry = place("alice", "k1", BODY);

        assertThat(retry.getResponse().getStatus()).isEqualTo(201);
        assertThat(retry.getResponse().getContentAsString()).isEqualTo(first.getResponse().getContentAsString());
        assertThat(retry.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat(first.getResponse().getHeader("Idempotent-Replayed")).isNull();
        assertThat(env.repository.count()).isEqualTo(1);
    }

    @Test
    void sameKeyDifferentBodyIs422Problem() throws Exception {
        place("alice", "k1", BODY);
        MvcResult r = place("alice", "k1", BODY.replace("\"quantity\":2", "\"quantity\":3"));

        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        JsonNode problem = json.readTree(r.getResponse().getContentAsString());
        assertThat(problem.get("type").asText()).endsWith("/idempotency-key-reuse");
        assertThat(problem.get("status").asInt()).isEqualTo(422);
    }

    @Test
    void validationFailureListsEachBadField() throws Exception {
        MvcResult r = place("alice", "k1",
                "{\"symbol\":\"btc\",\"side\":\"BUY\",\"quantity\":0,\"limitPrice\":\"-1\"}");

        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        JsonNode errors = json.readTree(r.getResponse().getContentAsString()).get("errors");
        assertThat(errors.has("symbol")).isTrue();
        assertThat(errors.has("quantity")).isTrue();
        assertThat(errors.has("limitPrice")).isTrue();
    }

    @Test
    void missingIdentityIs401() throws Exception {
        assertThat(place(null, "k1", BODY).getResponse().getStatus()).isEqualTo(401);
        mvc.perform(get("/v1/orders")).andExpect(status().isUnauthorized());
    }

    @Test
    void bolaAnotherUsersOrderIs404IndistinguishableFromAnOrderThatDoesNotExist() throws Exception {
        String location = place("alice", "k1", BODY).getResponse().getHeader("Location");
        String missing = "/v1/orders/ffffffff-ffff-ffff-ffff-ffffffffffff";

        MvcResult othersOrder = mvc.perform(get(location).header("X-User-Id", "mallory")).andReturn();
        MvcResult nonexistent = mvc.perform(get(missing).header("X-User-Id", "mallory")).andReturn();

        assertThat(othersOrder.getResponse().getStatus()).isEqualTo(404); // 403 would confirm it exists
        assertThat(nonexistent.getResponse().getStatus()).isEqualTo(404);
        // Same shape, so an enumeration script cannot tell "exists but not yours" from "does not exist".
        String a = othersOrder.getResponse().getContentAsString().replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "ID");
        String b = nonexistent.getResponse().getContentAsString().replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "ID");
        assertThat(a).isEqualTo(b);

        mvc.perform(get(location).header("X-User-Id", "alice")).andExpect(status().isOk());
    }

    @Test
    void listEndpointPagesWithOpaqueCursorOverHttp() throws Exception {
        for (int i = 0; i < 5; i++) place("alice", "k" + i, BODY);
        place("bob", "b0", BODY);

        JsonNode p1 = json.readTree(mvc.perform(get("/v1/orders?limit=3").header("X-User-Id", "alice"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(p1.get("data")).hasSize(3);
        String cursor = p1.get("nextCursor").asText();

        JsonNode p2 = json.readTree(mvc.perform(get("/v1/orders?limit=3&cursor=" + cursor).header("X-User-Id", "alice"))
                .andReturn().getResponse().getContentAsString());
        assertThat(p2.get("data")).hasSize(2);
        assertThat(p2.get("nextCursor").isNull()).isTrue();

        mvc.perform(get("/v1/orders?cursor=garbage!").header("X-User-Id", "alice"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM));
    }

    // ---- consumer-driven contract, verified against the REAL response --------------------------------

    private JsonNode contract() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/contracts/partner-bank-place-order.json")) {
            return json.readTree(in);
        }
    }

    private JsonNode realResponseBody() throws Exception {
        JsonNode req = contract().get("request");
        MvcResult r = mvc.perform(post(req.get("path").asText()).contentType(MediaType.APPLICATION_JSON)
                .content(req.get("body").toString())
                .header("X-User-Id", req.get("headers").get("X-User-Id").asText())
                .header("Idempotency-Key", req.get("headers").get("Idempotency-Key").asText())).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(contract().get("response").get("status").asInt());
        return json.readTree(r.getResponse().getContentAsString());
    }

    @Test
    void providerHonoursThePartnerBanksContract() throws Exception {
        assertThat(ContractChecker.verify(contract().get("response").get("body"), realResponseBody())).isEmpty();
    }

    @Test
    void addingAFieldToTheResponseDoesNotBreakTheContract() throws Exception {
        ObjectNode evolved = ((ObjectNode) realResponseBody()).put("feeEur", "0.25");
        assertThat(ContractChecker.verify(contract().get("response").get("body"), evolved)).isEmpty();
    }

    @Test
    void removingOrRenamingAFieldBreaksTheContract() throws Exception {
        JsonNode shape = contract().get("response").get("body");

        ObjectNode removed = ((ObjectNode) realResponseBody()).deepCopy();
        removed.remove("limitPrice");
        assertThat(ContractChecker.verify(shape, removed)).containsExactly("$.limitPrice is missing");

        // The Day 19 story: wallet renamed balance -> availableBalance, its own tests were green.
        ObjectNode renamed = ((ObjectNode) realResponseBody()).deepCopy();
        renamed.set("quantityOrdered", renamed.remove("quantity"));
        assertThat(ContractChecker.verify(shape, renamed)).containsExactly("$.quantity is missing");
    }

    @Test
    void changingAFieldTypeBreaksTheContract() throws Exception {
        JsonNode shape = contract().get("response").get("body");
        ObjectNode retyped = ((ObjectNode) realResponseBody()).deepCopy();
        retyped.put("limitPrice", 60000.5); // string -> number: float rounding for JS clients
        assertThat(ContractChecker.verify(shape, retyped)).containsExactly("$.limitPrice should be string but was number");    }
}
