package com.hnp.backendofflinefirst.repository;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.JpaEntityInformation;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The base of every repository: {@link #findAllById} asks in pieces.
 *
 * <p>PostgreSQL's protocol takes at most 65,535 bind parameters in one statement, and
 * {@code findAllById} binds one per id. The plant's register is 235,000 assets, so an Excel file
 * whose ceiling an administrator raised past 65,535 rows failed when it resolved the names of the
 * rows it had just read (R-35). Splitting here covers every caller, including the next one.
 */
public class ChunkedIdRepository<T, ID> extends SimpleJpaRepository<T, ID> {

    /** Far below the protocol's 65,535, and large enough that a page never needs a second query. */
    static final int MAX_IDS_PER_QUERY = 10_000;

    public ChunkedIdRepository(JpaEntityInformation<T, ?> entityInformation, EntityManager entityManager) {
        super(entityInformation, entityManager);
    }

    @Override
    public List<T> findAllById(Iterable<ID> ids) {
        if (!(ids instanceof Collection<ID> all) || all.size() <= MAX_IDS_PER_QUERY) {
            return super.findAllById(ids);
        }
        // One query answers a repeated id once; so must several.
        Set<ID> distinct = new LinkedHashSet<>(all);
        List<T> found = new ArrayList<>(distinct.size());
        List<ID> chunk = new ArrayList<>(MAX_IDS_PER_QUERY);
        for (ID id : distinct) {
            chunk.add(id);
            if (chunk.size() == MAX_IDS_PER_QUERY) {
                found.addAll(super.findAllById(chunk));
                chunk = new ArrayList<>(MAX_IDS_PER_QUERY);
            }
        }
        if (!chunk.isEmpty()) {
            found.addAll(super.findAllById(chunk));
        }
        return found;
    }
}
