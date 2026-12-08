package com.hnp.backendofflinefirst.util;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The window must hold exactly the pages the old {@code th:if} let through, for every current
 * page including one past the end, so the pager draws the same numbers and gaps as before.
 */
class PaginationViewHelperTest {

    private final PaginationViewHelper pagination = new PaginationViewHelper();

    @Test
    void theWindowIsWhatTheOldFilterKept() {
        for (int total = 1; total <= 12; total++) {
            for (int current = 0; current <= total + 3; current++) {
                for (int radius : new int[] {1, 2}) {
                    assertThat(pagination.window(current, total, radius))
                            .as("total=%d current=%d radius=%d", total, current, radius)
                            .isEqualTo(oldFilter(current, total, radius));
                }
            }
        }
    }

    @Test
    void eightThousandPagesYieldSevenNumbers() {
        assertThat(pagination.window(4_000, 8_201, 2)).containsExactly(0, 3_998, 3_999, 4_000, 4_001, 4_002, 8_200);
        assertThat(pagination.window(0, 0, 2)).isEmpty();
    }

    private static List<Integer> oldFilter(int current, int total, int radius) {
        return IntStream.range(0, total)
                .filter(p -> p == 0 || p == total - 1 || (p >= current - radius && p <= current + radius))
                .boxed().toList();
    }
}
