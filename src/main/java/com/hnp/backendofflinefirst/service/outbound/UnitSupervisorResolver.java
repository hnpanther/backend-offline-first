package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.UnitSupervisor;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UnitSupervisorRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorCount;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorOptions;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorUnits;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which supervisors a request names (roadmap §66.10.3) — one rule, used at the press, in the
 * standard envelope and in the preview.
 *
 * <ul>
 *   <li>Units: the need's own; or it and every unit above it, nearest first; or the nearest unit,
 *       walking up, that has any supervisor.</li>
 *   <li>Within a unit: the «سرپرست اصلی» ones first, then the rest, each group by personnel code —
 *       so «the first» is the main supervisor with the lowest code when any is marked and the
 *       lowest code otherwise, and the preview says which.</li>
 *   <li>Only active accounts with a personnel code; a skipped one is counted in the note. A person
 *       supervising two units in range appears once, at the nearest.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class UnitSupervisorResolver {

    /** Guards the walk up the unit tree against a loop an import might have left. */
    static final int MAX_LEVELS = 20;

    private final OperationalUnitRepository unitRepository;
    private final UnitSupervisorRepository supervisorRepository;
    private final UserRepository userRepository;

    /** One supervisor as sent: {@code level} 0 is the need's own unit, 1 its parent … */
    public record Supervisor(String personnelCode, String fullName, String unitCode, int level, boolean primary) {}

    /** The chosen supervisors, and what was skipped or assumed, for the request's note and the preview. */
    public record Resolution(List<Supervisor> supervisors, int skippedWithoutCode, boolean firstWithoutPrimary) {

        public String note() {
            List<String> parts = new ArrayList<>();
            if (skippedWithoutCode > 0) {
                parts.add(skippedWithoutCode + " سرپرست بدون کد پرسنلی کنار گذاشته شد");
            }
            if (firstWithoutPrimary) {
                parts.add("سرپرست اصلی تعیین نشده؛ نخستین بر اساس کد پرسنلی ارسال شد");
            }
            return parts.isEmpty() ? null : String.join("؛ ", parts);
        }
    }

    @Transactional(readOnly = true)
    public Resolution resolve(Long unitId, SupervisorOptions options) {
        SupervisorOptions opts = options == null ? SupervisorOptions.defaults() : options;
        List<OperationalUnit> chain = chain(unitId);
        if (chain.isEmpty()) {
            return new Resolution(List.of(), 0, false);
        }
        Map<Long, List<UnitSupervisor>> links = new HashMap<>();
        for (UnitSupervisor link : supervisorRepository.findByUnitIdIn(chain.stream().map(OperationalUnit::getId).toList())) {
            links.computeIfAbsent(link.getUnitId(), k -> new ArrayList<>()).add(link);
        }
        Set<Long> userIds = new HashSet<>();
        links.values().forEach(list -> list.forEach(l -> userIds.add(l.getUserId())));
        Map<Long, User> users = new HashMap<>();
        userRepository.findAllById(userIds).forEach(u -> users.put(u.getId(), u));

        List<Supervisor> out = new ArrayList<>();
        Set<Long> seen = new LinkedHashSet<>();
        int skipped = 0;
        boolean firstWithoutPrimary = false;
        for (int level = 0; level < chain.size(); level++) {
            OperationalUnit unit = chain.get(level);
            List<UnitSupervisor> unitLinks = new ArrayList<>(links.getOrDefault(unit.getId(), List.of()));
            List<Supervisor> here = new ArrayList<>();
            boolean anyPrimary = false;
            for (UnitSupervisor link : unitLinks) {
                User user = users.get(link.getUserId());
                if (user == null || !user.isActive() || seen.contains(user.getId())) {
                    continue;
                }
                String code = user.getPersonnelCode() == null ? "" : user.getPersonnelCode().trim();
                if (code.isEmpty()) {
                    skipped++;
                    continue;
                }
                seen.add(user.getId());
                anyPrimary |= link.isPrimary();
                here.add(new Supervisor(code, user.getFullName(), unit.getCode(), level, link.isPrimary()));
            }
            here.sort(Comparator.comparing(Supervisor::primary).reversed().thenComparing(Supervisor::personnelCode));
            if (!here.isEmpty() && out.isEmpty() && !anyPrimary) {
                firstWithoutPrimary = true;
            }
            out.addAll(here);
            if (opts.units() == SupervisorUnits.OWN) {
                break;
            }
            if (opts.units() == SupervisorUnits.NEAREST_WITH_ANY && !out.isEmpty()) {
                break;
            }
        }
        if (opts.count() == SupervisorCount.FIRST && out.size() > 1) {
            out = List.of(out.getFirst());
        }
        if (opts.count() == SupervisorCount.ALL) {
            firstWithoutPrimary = false;
        }
        return new Resolution(List.copyOf(out), skipped, firstWithoutPrimary && !out.isEmpty());
    }

    private List<OperationalUnit> chain(Long unitId) {
        List<OperationalUnit> chain = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        Long cursor = unitId;
        while (cursor != null && chain.size() < MAX_LEVELS && visited.add(cursor)) {
            OperationalUnit unit = unitRepository.findById(cursor).orElse(null);
            if (unit == null) {
                break;
            }
            chain.add(unit);
            cursor = unit.getParentId();
        }
        return chain;
    }
}
