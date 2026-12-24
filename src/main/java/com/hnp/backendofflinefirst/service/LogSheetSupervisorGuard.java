package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * Who may take a supervisor's decision about a round: the supervisor of its unit, or somebody who
 * supervises every unit. The endpoint permission says which decisions a role has; this says over
 * which rounds.
 */
@Component
@RequiredArgsConstructor
public class LogSheetSupervisorGuard {

    private final OperationalUnitScopeService scopeService;

    public boolean supervises(Long userId, Long operationalUnitId) {
        return SecurityUtils.hasCapability(Capabilities.SUPERVISE_ANY_UNIT)
                || (userId != null && scopeService.isSupervisorOf(userId, operationalUnitId));
    }

    public boolean supervises(Long userId, LogSheet sheet) {
        return supervises(userId, sheet.getOperationalUnitId());
    }

    public void require(Long userId, LogSheet sheet) {
        if (!supervises(userId, sheet)) {
            throw new AccessDeniedException("You are not the supervisor of this unit.");
        }
    }
}
