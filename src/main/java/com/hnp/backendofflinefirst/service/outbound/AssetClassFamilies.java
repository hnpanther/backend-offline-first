package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** «کلاس» of a button's conditions: the chosen class and its sub-classes, as everywhere a class is chosen. */
@Component
@RequiredArgsConstructor
class AssetClassFamilies {

    private final AssetClassRepository classRepository;

    boolean allows(List<Long> chosen, Long classId) {
        if (chosen.isEmpty()) {
            return true;
        }
        if (classId == null) {
            return false;
        }
        return chosen.contains(classId)
                || classRepository.findById(classId).map(AssetClass::getParentId).filter(chosen::contains).isPresent();
    }
}
