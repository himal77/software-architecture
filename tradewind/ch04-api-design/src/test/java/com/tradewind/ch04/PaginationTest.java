package com.tradewind.ch04;

import com.tradewind.ch04.Fixtures.Env;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.tradewind.ch04.Fixtures.buy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaginationTest {

    private final Env env = new Env();

    private void placeOrders(String user, int count, String keyPrefix) {
        for (int i = 0; i < count; i++) {
            env.service.place(user, keyPrefix + i, buy("BTC/EUR", 1, "100." + i));
        }
    }

    @Test
    void cursorPagingSeesEveryRowExactlyOnceEvenWhenRowsAreInsertedBetweenPages() {
        placeOrders("alice", 10, "a");
        List<String> seen = new ArrayList<>();

        Page<OrderResponse> p1 = env.service.list("alice", null, 4);
        p1.data().forEach(o -> seen.add(o.id()));

        placeOrders("alice", 3, "late"); // new orders arrive while the client is mid-scroll

        Page<OrderResponse> p2 = env.service.list("alice", p1.nextCursor(), 4);
        p2.data().forEach(o -> seen.add(o.id()));
        Page<OrderResponse> p3 = env.service.list("alice", p2.nextCursor(), 4);
        p3.data().forEach(o -> seen.add(o.id()));

        // The 3 late orders are newer than the cursor, so they belong to "page 0" the client already
        // passed; the remaining 10 original orders are each delivered once.
        assertThat(seen).hasSize(10).doesNotHaveDuplicates();
        assertThat(p3.nextCursor()).isNull();
    }

    @Test
    void offsetPagingDuplicatesRowsWhenARowIsInsertedBetweenPages() {
        // Same scenario with page=N semantics: the contrast that justifies cursors.
        placeOrders("alice", 10, "a");
        List<Order> page1 = env.repository.pageByOffset("alice", 0, 4);

        placeOrders("alice", 1, "late"); // newest-first: everything shifts down by one

        List<Order> page2 = env.repository.pageByOffset("alice", 4, 4);
        // The last row of page 1 is pushed onto page 2 and is delivered a second time.
        assertThat(page2).contains(page1.get(3));
    }

    @Test
    void pagesAreNewestFirstAndOnlyContainTheCallersOrders() {
        placeOrders("alice", 3, "a");
        placeOrders("bob", 3, "b");

        Page<OrderResponse> page = env.service.list("alice", null, null);

        assertThat(page.data()).hasSize(3);
        assertThat(page.data()).extracting(OrderResponse::id).isSortedAccordingTo(java.util.Comparator.<String>reverseOrder());
        assertThat(env.repository.pageBefore("alice", null, 100)).allMatch(o -> o.ownerId().equals("alice"));
    }

    @Test
    void lastPageHasNoNextCursorAndExactMultipleDoesNotInventAnEmptyExtraPage() {
        placeOrders("alice", 4, "a");
        Page<OrderResponse> exact = env.service.list("alice", null, 4);
        assertThat(exact.data()).hasSize(4);
        assertThat(exact.nextCursor()).isNull(); // limit+1 fetch: no phantom empty page
    }

    @Test
    void limitIsClampedSoOneClientCannotRequestTheWholeTable() {
        placeOrders("alice", 3, "a");
        // 1_000_000 is silently capped to MAX_LIMIT; 0 and negatives become 1.
        assertThat(env.service.list("alice", null, 1_000_000).data()).hasSize(3);
        assertThat(env.service.list("alice", null, -5).data()).hasSize(1);
    }

    @Test
    void cursorIsOpaqueAndMalformedOrForgedCursorsAreRejected() {
        placeOrders("alice", 3, "a");
        String cursor = env.service.list("alice", null, 1).nextCursor();

        assertThat(cursor).doesNotContain("=").doesNotMatch("\\d+");
        assertThatThrownBy(() -> env.service.list("alice", "not-a-cursor!!", 5))
                .isInstanceOf(PageCursor.InvalidCursorException.class);
        assertThatThrownBy(() -> env.service.list("alice", java.util.Base64.getUrlEncoder()
                .encodeToString("c1:abc".getBytes()), 5))
                .isInstanceOf(PageCursor.InvalidCursorException.class);
    }

    @Test
    void aForgedCursorCannotLeakAnotherUsersOrders() {
        placeOrders("alice", 3, "a");
        placeOrders("bob", 3, "b");
        String bobsCursor = env.service.list("bob", null, 1).nextCursor();

        // Alice replays Bob's cursor: the owner filter is applied on every request, not stored in the cursor.
        Page<OrderResponse> page = env.service.list("alice", bobsCursor, 10);
        List<String> aliceIds = env.repository.pageBefore("alice", null, 100).stream()
                .map(o -> o.id().toString()).toList();
        assertThat(page.data()).extracting(OrderResponse::id).isSubsetOf(aliceIds);
    }
}
