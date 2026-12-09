package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FormLayout;
import com.hnp.backendofflinefirst.entity.FormSchemaVersion;
import com.hnp.backendofflinefirst.repository.FormSchemaVersionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FormSchemaPublishTest {

    @Mock FormSchemaVersionRepository repository;
    @InjectMocks FormSchemaService schemas;

    @Test
    void theSameFieldsWithoutAnInstructionReuseTheExistingVersion() {
        FormSchemaVersion existing = version(4L, List.of(field("temp")));
        when(repository.findFirstByFormDefinitionIdOrderByIdDesc(1L)).thenReturn(Optional.of(existing));

        assertThat(schemas.publish(1L, List.of(field("temp")))).isEqualTo(4L);
        verify(repository, never()).save(any());
    }

    @Test
    void addingAnInstructionPublishesANewVersionEvenWhenTheFieldsDidNotChange() {
        FormSchemaVersion existing = version(4L, List.of(field("temp")));
        when(repository.findFirstByFormDefinitionIdOrderByIdDesc(1L)).thenReturn(Optional.of(existing));
        when(repository.save(any())).thenAnswer(invocation -> {
            FormSchemaVersion saved = invocation.getArgument(0);
            saved.setId(5L);
            return saved;
        });

        Long id = schemas.publish(1L, List.of(field("temp")), List.of(FormLayout.Item.instruction(1L, "بخوانید")));

        ArgumentCaptor<FormSchemaVersion> saved = ArgumentCaptor.forClass(FormSchemaVersion.class);
        verify(repository).save(saved.capture());
        assertThat(id).isEqualTo(5L);
        assertThat(saved.getValue().getLayout()).extracting(FormLayout.Item::getBody).containsExactly("بخوانید");
        assertThat(saved.getValue().getFields()).extracting(FieldDefinitionSnapshot::getKey).containsExactly("temp");
    }

    private static FormSchemaVersion version(long id, List<FieldDefinitionSnapshot> fields) {
        FormSchemaVersion version = new FormSchemaVersion();
        version.setId(id);
        version.setFormDefinitionId(1L);
        version.setFields(fields);
        return version;
    }

    private static FieldDefinitionSnapshot field(String key) {
        FieldDefinitionSnapshot snapshot = new FieldDefinitionSnapshot();
        snapshot.setKey(key);
        return snapshot;
    }
}
