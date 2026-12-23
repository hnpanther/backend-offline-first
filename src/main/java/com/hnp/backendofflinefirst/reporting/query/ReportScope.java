package com.hnp.backendofflinefirst.reporting.query;

import java.util.Set;

/** The units one run may see. No units and not all of them means no rows, never every row. */
public record ReportScope(boolean allUnits, Set<Long> unitIds) {

    public static final ReportScope ALL = new ReportScope(true, Set.of());

    public ReportScope {
        unitIds = Set.copyOf(unitIds);
    }

    /** @param visible {@code AssetAccessService.visibleUnitIds()}: null is «no limit» there, and only there */
    public static ReportScope of(Set<Long> visible) {
        return visible == null ? ALL : new ReportScope(false, visible);
    }

    public boolean nothing() {
        return !allUnits && unitIds.isEmpty();
    }
}
