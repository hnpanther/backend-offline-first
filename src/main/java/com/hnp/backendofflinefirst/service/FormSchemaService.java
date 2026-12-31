package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FormLayout;
import com.hnp.backendofflinefirst.entity.FormSchemaVersion;
import com.hnp.backendofflinefirst.repository.FormSchemaVersionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Versions are server-owned, immutable snapshots; legacy clients can provide fields for an exact server-side match. */
@Service
@RequiredArgsConstructor
public class FormSchemaService {
    private final FormSchemaVersionRepository repository;

    @Transactional
    public Long publish(Long formId, List<FieldDefinitionSnapshot> fields) {
        return publish(formId, fields, null);
    }

    @Transactional
    public Long publish(Long formId, List<FieldDefinitionSnapshot> fields, List<FormLayout.Item> layout) {
        var latest = repository.findFirstByFormDefinitionIdOrderByIdDesc(formId);
        List<FormLayout.Item> wanted = FormLayout.stored(layout);
        if (latest.isPresent() && samePublication(latest.get(), fields, wanted)) {
            return latest.get().getId();
        }
        return storeVersion(formId, fields, wanted);
    }

    @Transactional
    public Map<Long, Long> publishAll(Map<Long, List<FieldDefinitionSnapshot>> snapshots,
                                      Map<Long, List<FormLayout.Item>> layouts) {
        var latest = new HashMap<Long, FormSchemaVersion>();
        repository.latestForForms(snapshots.keySet()).forEach(v -> latest.put(v.getFormDefinitionId(), v));
        var ids = new HashMap<Long, Long>();
        snapshots.forEach((id, fields) -> {
            var version = latest.get(id);
            List<FormLayout.Item> wanted = FormLayout.stored(layouts == null ? null : layouts.get(id));
            ids.put(id, version != null && samePublication(version, fields, wanted)
                    ? version.getId()
                    : storeVersion(id, fields, wanted));
        });
        return ids;
    }

    private static boolean samePublication(FormSchemaVersion version, List<FieldDefinitionSnapshot> fields,
                                           List<FormLayout.Item> layout) {
        return version.getFields().equals(fields)
                && Objects.equals(FormLayout.stored(version.getLayout()), layout);
    }

    private Long storeVersion(Long formId, List<FieldDefinitionSnapshot> fields, List<FormLayout.Item> layout) {
        // Concurrent catalog reads may publish equivalent versions. Both remain valid;
        // correctness does not depend on a singleton latest version or a client hash.
        FormSchemaVersion version = new FormSchemaVersion();
        version.setFormDefinitionId(formId);
        version.setFields(fields);
        version.setLayout(layout);
        version.setCreatedAt(System.currentTimeMillis());
        return repository.save(version).getId();
    }

    /** Mobile recovery compares the whole old definition, including labels, units and validation. */
    @Transactional(readOnly = true)
    public Optional<List<FieldDefinitionSnapshot>> matchPublished(
            Long formId, List<FieldDefinitionSnapshot> evidence) {
        return matchingVersion(formId, evidence).map(FormSchemaVersion::getFields);
    }

    @Transactional(readOnly = true)
    public Optional<FormSchemaVersion> matchingVersion(Long formId, List<FieldDefinitionSnapshot> evidence) {
        var page = PageRequest.of(0, 16);
        while (true) {
            var versions = repository.findByFormDefinitionIdOrderByIdDesc(formId, page);
            for (var version : versions) {
                if (FieldDefinitionSnapshot.sameAsCopy(version.getFields(), evidence)) return Optional.of(version);
            }
            if (!versions.hasNext()) return Optional.empty();
            page = page.next();
        }
    }

    @Transactional(readOnly = true)
    public Optional<List<FieldDefinitionSnapshot>> findPublished(Long formId, Long versionId) {
        return publishedVersion(formId, versionId).map(FormSchemaVersion::getFields);
    }

    @Transactional(readOnly = true)
    public Optional<FormSchemaVersion> publishedVersion(Long formId, Long versionId) {
        return repository.findByIdAndFormDefinitionId(versionId, formId);
    }
}
