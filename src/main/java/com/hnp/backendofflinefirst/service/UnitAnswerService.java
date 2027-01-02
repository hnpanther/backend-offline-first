package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldChoice;
import com.hnp.backendofflinefirst.domain.UnitValues;
import com.hnp.backendofflinefirst.dto.UnitChoiceDto;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/** The units a form field offers, and the server's stamp on the one that was chosen (V92). */
@Service
@RequiredArgsConstructor
public class UnitAnswerService {

    private final OperationalUnitRepository unitRepository;

    /** The names of every unit these fields offer, by name; empty, without a query, when none is a unit field. */
    @Transactional(readOnly = true)
    public List<UnitChoiceDto> offered(Collection<FieldDefinition> fields) {
        if (!UnitValues.any(fields)) {
            return List.of();
        }
        Set<Long> ids = new TreeSet<>();
        for (FieldDefinition field : fields) {
            if (field != null && UnitValues.isUnitField(field.getDataType())) {
                Set<Long> listed = UnitValues.choices(field.getValidation());
                if (listed == null) {
                    return named(unitRepository.findAll());
                }
                ids.addAll(listed);
            }
        }
        return ids.isEmpty() ? List.of() : named(unitRepository.findAllById(ids));
    }

    /** One field's options for a panel page, with the stored unit first when it is no longer offered. */
    @Transactional(readOnly = true)
    public List<UnitChoiceDto> options(FieldDefinition field, Object current) {
        List<UnitChoiceDto> offered = offered(List.of(field));
        Long chosen = UnitValues.idOf(current);
        if (chosen == null || !UnitValues.isStamp(current) || offered.stream().anyMatch(unit -> unit.id().equals(chosen))) {
            return offered;
        }
        Map<?, ?> stored = (Map<?, ?>) current;
        List<UnitChoiceDto> out = new java.util.ArrayList<>(offered);
        out.addFirst(new UnitChoiceDto(chosen, Objects.toString(stored.get(UnitValues.KEY_CODE), null),
                Objects.toString(stored.get(UnitValues.KEY_NAME), null)));
        return out;
    }

    /** {@link FieldChoice#of} with the units a condition may name. */
    @Transactional(readOnly = true)
    public FieldChoice choice(FieldDefinition field) {
        FieldChoice choice = FieldChoice.of(field);
        return !UnitValues.isUnitField(field.getDataType()) ? choice
                : choice.withOptions(offered(List.of(field)).stream()
                        .map(unit -> new FieldChoice.Option(String.valueOf(unit.id()), unit.label())).toList());
    }

    /**
     * The chosen unit under its code and name of today. The same unit as before keeps the earlier stamp: saving an
     * old answer again must not rename it, nor refuse it because the author has since shortened the list.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> stamp(Map<String, Object> formData, Map<String, Object> previous, List<FieldDefinition> defs) {
        if (formData == null || formData.isEmpty() || !UnitValues.any(defs)) {
            return formData;
        }
        Map<String, Object> out = new LinkedHashMap<>(formData);
        for (FieldDefinition def : defs) {
            if (!UnitValues.isUnitField(def.getDataType()) || !formData.containsKey(def.getKey())) {
                continue;
            }
            Long chosen = UnitValues.idOf(formData.get(def.getKey()));
            if (chosen == null) {
                out.remove(def.getKey());
                continue;
            }
            Object before = previous == null ? null : previous.get(def.getKey());
            if (UnitValues.isStamp(before) && chosen.equals(UnitValues.idOf(before))) {
                out.put(def.getKey(), before);
                continue;
            }
            OperationalUnit unit = UnitValues.offers(def.getValidation(), chosen) ? unitRepository.findById(chosen).orElse(null) : null;
            if (unit == null) {
                throw new IllegalArgumentException("This unit is not offered by the field: "
                        + (def.getLabel() == null || def.getLabel().isBlank() ? def.getKey() : def.getLabel()));
            }
            out.put(def.getKey(), UnitValues.stamp(unit.getId(), unit.getCode(), unit.getName()));
        }
        return out;
    }

    /** The author's own list must name units that exist. */
    @Transactional(readOnly = true)
    public void requireKnown(Map<String, Object> validation) {
        Set<Long> ids = UnitValues.choices(validation);
        if (ids != null && unitRepository.findAllById(ids).size() != ids.size()) {
            throw new IllegalArgumentException("One of the chosen units no longer exists.");
        }
    }

    private static List<UnitChoiceDto> named(Collection<OperationalUnit> units) {
        return units.stream().map(unit -> new UnitChoiceDto(unit.getId(), unit.getCode(), unit.getName()))
                .sorted(Comparator.comparing(unit -> Objects.toString(unit.name(), ""))).toList();
    }
}
