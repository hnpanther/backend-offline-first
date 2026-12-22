package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkedIdRepositoryIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired AssetClassRepository classes;

    @Test
    @Transactional
    @DisplayName("R-35: more ids than one statement can bind are read in pieces, each row once")
    void moreIdsThanOneStatementTakes() {
        AssetClass first = named("first");
        AssetClass last = named("last");
        List<Long> ids = new ArrayList<>();
        ids.add(first.getId());
        // Ids nothing has, past PostgreSQL's 65,535 parameters.
        LongStream.range(0, 70_000).forEach(i -> ids.add(-1L - i));
        ids.add(last.getId());
        ids.add(first.getId());

        assertThat(classes.findAllById(ids)).extracting(AssetClass::getId)
                .containsExactlyInAnyOrder(first.getId(), last.getId());
        assertThat(classes.findAllById(List.of())).isEmpty();
    }

    private AssetClass named(String suffix) {
        AssetClass c = new AssetClass();
        c.setName("chunk-" + suffix + "-" + System.nanoTime());
        c.setCreatedAt(System.currentTimeMillis());
        c.setUpdatedAt(System.currentTimeMillis());
        return classes.saveAndFlush(c);
    }
}
