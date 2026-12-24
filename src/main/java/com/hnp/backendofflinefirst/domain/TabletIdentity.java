package com.hnp.backendofflinefirst.domain;

/** What a tablet is known by (V80): enrolment is optional, so there are two answers. */
public enum TabletIdentity {
    /** An approved row of {@code devices}. */
    DEVICE,
    /** No enrolment: the last session of the user who signed in on it. */
    SESSION
}
