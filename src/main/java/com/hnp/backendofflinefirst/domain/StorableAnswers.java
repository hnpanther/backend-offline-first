package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.List;
import java.util.Map;

/**
 * What of one page's submitted answers may be stored: the one funnel every write of
 * {@code log_sheet_entries.form_data}, a round's own answers and a form's answers passes through — the
 * web draft and completion, a tablet's submission and progress push, a kept submission a supervisor
 * accepts, and a form's draft and final submit.
 *
 * <p>Three filters. {@code retainKnownKeys} drops keys the sheet's frozen schema does not define and
 * canonicalises attachment and location values. {@code answeredOnly} then drops the keys that
 * carry no answer, so an asset nobody filled stores {@code {}}. The second is needed because the
 * callers submit every entry of the sheet, not just the ones that changed: without it one save
 * writes {@code {"Bar": "", "Status": ""}} onto every asset — the damage V4 exists to repair, which
 * also defeated the PWA's merge. {@code askedOnly} last removes the answer of a field whose condition
 * does not hold ({@link FieldDependencies}): a record must not answer what nobody was asked.
 */
public final class StorableAnswers {

    private StorableAnswers() {
    }

    /**
     * @param entryDefs <b>this asset's</b> resolved schema, never its class's. A field a
     *                  {@code FULL} asset adds is not in the class list, and the operator's value
     *                  would be dropped on the way to the database, silently.
     */
    public static Map<String, Object> of(Map<String, Object> formData, List<FieldDefinition> entryDefs) {
        List<FieldDefinition> defs = entryDefs == null ? List.of() : entryDefs;
        Map<String, Object> answers = FieldDependencies.askedOnly(FormDataValidationSupport.answeredOnly(
                FormDataValidationSupport.retainKnownKeys(formData, defs)), defs);
        // Calculated fields last: the server's value replaces whatever the client sent, computed
        // from the operands that survived the filters (roadmap §64 D3–D4).
        return CalculatedValues.stamp(answers, FieldDependencies.asked(defs, answers));
    }
}
