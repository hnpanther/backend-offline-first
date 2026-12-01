package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FormMediaReferences.Ref;
import com.hnp.backendofflinefirst.entity.Attachment;

import java.util.List;
import java.util.Objects;

/**
 * Whether a form answer's attachment ids are files of this filing, in the cell that names them.
 *
 * <p>An id that has not been uploaded yet is missing. An id that exists on another filing, or
 * on another row of this one, does not satisfy the cell that cites it.
 */
public final class FormMediaDelivery {

    private FormMediaDelivery() {
    }

    public static boolean matches(Long submissionId, Ref ref, Attachment file) {
        if (submissionId == null || ref == null || file == null || ref.id() == null) {
            return false;
        }
        return submissionId.equals(file.getFormSubmissionId())
                && ref.id().equals(file.getId())
                && ref.fieldKey().equals(file.getFieldKey())
                && ref.kind() == file.getKind()
                && Objects.equals(ref.rowId(), file.getLineRowId())
                && Objects.equals(ref.columnKey(), file.getLineColumnKey());
    }

    /** True when every named id has a matching file. An empty list is delivered. */
    public static boolean allDelivered(Long submissionId, List<Ref> required, List<Attachment> files) {
        if (required == null || required.isEmpty()) {
            return true;
        }
        if (submissionId == null || files == null) {
            return false;
        }
        for (Ref ref : required) {
            boolean found = false;
            for (Attachment file : files) {
                if (matches(submissionId, ref, file)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    /**
     * A file that already exists must belong to the cell that names it. An id with no row yet
     * is still waiting to be uploaded and is allowed on a draft.
     */
    public static boolean belongsWhenPresent(Long submissionId, List<Ref> required, List<Attachment> existing) {
        if (required == null || required.isEmpty() || existing == null || existing.isEmpty()) {
            return true;
        }
        for (Ref ref : required) {
            for (Attachment file : existing) {
                if (file.getId() != null && file.getId().equals(ref.id()) && !matches(submissionId, ref, file)) {
                    return false;
                }
            }
        }
        return true;
    }
}
