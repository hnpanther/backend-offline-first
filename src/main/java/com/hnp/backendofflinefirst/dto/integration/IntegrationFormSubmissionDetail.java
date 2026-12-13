package com.hnp.backendofflinefirst.dto.integration;

import java.util.List;

/**
 * One finished form filing in full (V68): the fields as they stood when it was frozen, every answer
 * against them, and what happened to it since.
 *
 * @param summary       the same object the list publishes
 * @param fields        the form's fields as frozen onto this filing — never today's definition,
 *                      so a field renamed or removed later still labels this filing's answer
 * @param values        one per field, in field order. The same record a log sheet's value is, so
 *                      a client that reads one reads the other
 * @param actions       submissions, approvals, voids and reopenings, oldest first
 * @param revisionCount how many earlier versions of the answers exist — each reopening that was
 *                      submitted again adds one. Zero for a filing never corrected
 */
public record IntegrationFormSubmissionDetail(
        IntegrationFormSubmissionSummary summary,
        List<Field> fields,
        List<IntegrationLogSheetDetail.Value> values,
        List<Action> actions,
        int revisionCount) {

    /**
     * One field as it stood when the filing was frozen.
     *
     * @param key      what {@code values} is keyed by
     * @param label    Persian display label
     * @param dataType number, text, select, asset, lookup, signature, lines, …
     * @param unit     unit of measure, when it has one
     * @param required whether it had to be answered
     * @param order    display order
     * @param columns  the columns of a {@code lines} field — each row of its value is an object
     *                 keyed by these; empty for every other type
     */
    public record Field(String key, String label, String dataType, String unit,
                        boolean required, Integer order, List<Column> columns) {}

    /** One column of a {@code lines} field. */
    public record Column(String key, String label, String dataType, boolean required) {}

    /**
     * One review or lifecycle action.
     *
     * @param action  SUBMIT, APPROVE, UNAPPROVE, VOID, UNVOID or REOPEN
     * @param at      when it happened, as recorded by the surface that did it
     * @param by      who did it
     * @param source  WEB, MOBILE or SERVER
     * @param comment what the reviewer wrote, if anything — the reason for a void, typically
     */
    public record Action(String action, String at, IntegrationReferences.Person by,
                         String source, String comment) {}
}
