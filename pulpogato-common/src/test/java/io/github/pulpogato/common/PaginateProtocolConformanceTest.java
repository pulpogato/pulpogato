package io.github.pulpogato.common;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.pulpogato.common.cache.conformance.PaginateProtocolState;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class PaginateProtocolConformanceTest {
    @Test
    void bothPaginationAdaptersReplayEveryCompletedModelBudget() {
        List<PaginateProtocolState> states;
        try (var exported = PaginateProtocolState.stream()) {
            states = exported.filter(state -> state.terminal().equals("Complete"))
                    .toList();
        }
        assertThat(states).hasSizeGreaterThanOrEqualTo(6);
        assertThat(states.stream()
                        .map(state -> state.mode() + "/" + state.maxPages())
                        .collect(java.util.stream.Collectors.toSet()))
                .hasSize(6);

        for (var state : states) {
            assertThat(state.fetched()).containsExactlyElementsOf(state.consumed());
            assertThat(state.items()).hasSize(2 * state.maxPages());
            for (var reactive : List.of(false, true)) {
                replay(state.maxPages(), state.fetched(), state.items(), reactive);
            }
        }
    }

    private static void replay(int maxPages, List<String> expectedPages, List<String> expectedItems, boolean reactive) {
        var fetched = new ArrayList<String>();
        var consumedItems = new AtomicInteger();
        var paginate = new Paginate();
        List<String> actualItems;
        if (reactive) {
            actualItems = paginate.fromReactive(
                            maxPages,
                            page -> {
                                assertThat(page).isLessThanOrEqualTo(consumedItems.get() / 2 + 2L);
                                fetched.add(Long.toString(page));
                                return Mono.just(pageItems(page));
                            },
                            (page, items) -> page < maxPages)
                    .doOnNext(item -> consumedItems.incrementAndGet())
                    .collectList()
                    .block();
        } else {
            actualItems = paginate.from(
                            maxPages,
                            page -> {
                                fetched.add(Long.toString(page));
                                return pageItems(page);
                            },
                            (page, items) -> page < maxPages)
                    .toList();
        }

        var description = (reactive ? "reactive" : "blocking") + "/maxPages=" + maxPages;
        assertThat(fetched).as(description).containsExactlyElementsOf(expectedPages);
        assertThat(fetched).as(description).doesNotHaveDuplicates();
        assertThat(actualItems).as(description).containsExactlyElementsOf(expectedItems);
    }

    private static List<String> pageItems(long page) {
        return List.of(page + ":a", page + ":b");
    }
}
