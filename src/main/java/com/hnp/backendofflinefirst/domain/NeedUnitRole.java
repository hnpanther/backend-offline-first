package com.hnp.backendofflinefirst.domain;

/** What a unit is to a maintenance need (V92). */
public enum NeedUnitRole {
    /** Sees the need and does the work. */
    OWNER,
    /** Reported it to another unit: sees what becomes of it and moves nothing. */
    REPORTER
}
