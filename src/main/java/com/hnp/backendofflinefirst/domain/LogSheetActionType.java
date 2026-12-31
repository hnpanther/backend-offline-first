package com.hnp.backendofflinefirst.domain;

/** Auditable lifecycle actions recorded in {@code log_sheet_action_log}. */
public enum LogSheetActionType {
    GENERATE,
    CLAIM,
    RELEASE,
    ASSIGN,
    REASSIGN,
    TAKEOVER,
    EXTEND,
    ADMIN_REOPEN,
    APPROVE,
    UNAPPROVE,
    VOID,
    UNVOID,
    CANCEL,
    START,
    COMPLETE,
    SUBMIT,
    EXPIRE,
    SUPERSEDE,
    /** V79: a supervisor made a kept submission the main one of its round. */
    ACCEPT_SUBMISSION,
    /** V87: a supervisor chose, rejected, put back or corrected the reading of one asset. */
    READING_DECISION,
    /** V79: somebody said why the round was not done, or was finished incomplete. */
    EXCUSE_REQUEST,
    EXCUSE_APPROVE,
    EXCUSE_REJECT,
    /** V79: an excuse was taken back, or overtaken by what happened to the round. */
    EXCUSE_WITHDRAW,
    /** V89: a button asked another system for something, or that system answered. */
    EXTERNAL_REQUEST
}
