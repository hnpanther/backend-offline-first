package com.hnp.backendofflinefirst.domain;

/** Where the hardware is in the plant. A retired row stays, and its inventory tag is not reused. */
public enum TabletLifecycle {
    SPARE,
    IN_SERVICE,
    REPAIR,
    RETIRED
}
