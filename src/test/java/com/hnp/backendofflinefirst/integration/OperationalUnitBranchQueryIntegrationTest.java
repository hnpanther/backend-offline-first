package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Issue R-53: a supervisor's branch is read by one recursive query, not by loading every unit. */
@Transactional
class OperationalUnitBranchQueryIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired OperationalUnitRepository units;

    @Test
    void aBranchIsTheUnitAndEverythingBelowItAtAnyDepth() {
        Long a = unit("A", null), b = unit("B", a), c = unit("C", a), d = unit("D", b), e = unit("E", d), z = unit("Z", null);

        assertThat(units.findIdsWithDescendants(Set.of(a))).containsExactlyInAnyOrder(a, b, c, d, e);
        assertThat(units.findIdsWithDescendants(Set.of(b))).containsExactlyInAnyOrder(b, d, e);
        assertThat(units.findIdsWithDescendants(Set.of(b, a, z))).as("overlapping seeds").containsExactlyInAnyOrder(a, b, c, d, e, z);
        assertThat(units.findIdsWithDescendants(List.of(-1L))).isEmpty();
    }

    @Test
    void aLoopOfParentsEndsAndReachesEachUnitOnce() {
        Long a = unit("L1", null), b = unit("L2", a);
        OperationalUnit first = units.findById(a).orElseThrow();
        first.setParentId(b);
        units.saveAndFlush(first);

        assertThat(units.findIdsWithDescendants(Set.of(a))).containsExactlyInAnyOrder(a, b);
    }

    private Long unit(String code, Long parent) {
        OperationalUnit unit = new OperationalUnit();
        unit.setCode("branch-" + code + "-" + System.nanoTime());
        unit.setName("Branch " + code);
        unit.setParentId(parent);
        unit.setCreatedAt(1L);
        unit.setUpdatedAt(1L);
        return units.saveAndFlush(unit).getId();
    }
}
