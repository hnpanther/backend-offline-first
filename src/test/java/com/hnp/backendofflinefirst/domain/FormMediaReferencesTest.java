package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.service.AttachmentReferences;
import com.hnp.backendofflinefirst.service.FormMediaDelivery;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FormMediaReferencesTest {

    @Test
    void aLinePhotoIsRequiredAndAForeignFileDoesNotSatisfyIt() {
        FieldDefinition photo = new FieldDefinition();
        photo.setKey("shot");
        photo.setDataType("image");
        FieldDefinition group = new FieldDefinition();
        group.setKey("faults");
        group.setDataType(LineGroups.TYPE);
        group.setValidation(LineGroups.definition("ASSET_PARAMETERS", "pump", 0, 5, List.of(
                Map.of("key", "picture", "label", "عکس", "dataType", "image"))));

        var refs = FormMediaReferences.named(List.of(photo, group), Map.of(
                "shot", AttachmentReferences.toValue(List.of("header-1")),
                "faults", List.of(
                        Map.of("rowId", "r1", "picture", AttachmentReferences.toValue(List.of("row-1"))),
                        Map.of("rowId", "r2", "parameterKey", "plate", "parameterDataType", "image",
                                "parameterValue", AttachmentReferences.toValue(List.of("plate-1"))))));

        assertThat(refs).extracting(FormMediaReferences.Ref::id)
                .containsExactly("header-1", "row-1", "plate-1");

        Attachment own = file("row-1", 8L, "faults", "r1", "picture", AttachmentKind.IMAGE);
        Attachment foreign = file("plate-1", 9L, "faults", "r2", "parameterValue", AttachmentKind.IMAGE);
        Attachment header = file("header-1", 8L, "shot", null, null, AttachmentKind.IMAGE);
        assertThat(FormMediaDelivery.allDelivered(8L, refs, List.of(header, own, foreign))).isFalse();
        foreign.setFormSubmissionId(8L);
        assertThat(FormMediaDelivery.allDelivered(8L, refs, List.of(header, own, foreign))).isTrue();

        Attachment otherCell = file("row-1", 8L, "faults", "r2", "picture", AttachmentKind.IMAGE);
        assertThat(FormMediaDelivery.belongsWhenPresent(8L, refs, List.of(otherCell))).isFalse();
    }

    private static Attachment file(String id, Long submissionId, String field, String row, String column,
                                   AttachmentKind kind) {
        Attachment attachment = new Attachment();
        attachment.setId(id);
        attachment.setFormSubmissionId(submissionId);
        attachment.setFieldKey(field);
        attachment.setLineRowId(row);
        attachment.setLineColumnKey(column);
        attachment.setKind(kind);
        return attachment;
    }
}
