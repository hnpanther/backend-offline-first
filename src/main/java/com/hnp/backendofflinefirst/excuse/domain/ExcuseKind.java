package com.hnp.backendofflinefirst.excuse.domain;

/** What an excuse is about. */
public enum ExcuseKind {
    /** The round was not done: nobody took it, or whoever took it could not walk it. */
    NOT_DONE("انجام‌نشده"),
    /** The round was finished with work left undone; its readings are valid. */
    UNFINISHED("پایان ناتمام");

    private final String label;

    ExcuseKind(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
