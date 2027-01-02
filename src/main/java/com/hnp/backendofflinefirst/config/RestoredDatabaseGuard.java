package com.hnp.backendofflinefirst.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * On the first start after a restored backup, moves every id counter past the ids the lost days had
 * given out (issue R-72, V85). A tablet that still holds work under such an id is then told «not found»
 * and keeps it, instead of delivering it into a new record that happens to have the same number.
 *
 * <p>Not an {@code ApplicationRunner}: those run while the web server already answers. A failure stops
 * the start, because running on would mix two records without anybody noticing.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RestoredDatabaseGuard implements SmartInitializingSingleton {

    private final JdbcTemplate jdbc;

    @Override
    public void afterSingletonsInstantiated() {
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT public.skip_ids_after_restore()", Boolean.class))) {
            log.warn("This database was restored from a backup or moved: new ids start more than 100,000 higher, "
                    + "so that nothing a tablet still holds meets another record under the same id.");
        }
    }
}
