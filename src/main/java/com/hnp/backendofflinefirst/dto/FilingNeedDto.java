package com.hnp.backendofflinefirst.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;

/**
 * What became of a filing, for whoever filed it (V92): one need it raised. No unit, person or request to
 * another system is named.
 *
 * @param state      {@code OPEN}, {@code IN_PROGRESS}, {@code DONE} or {@code CANCELLED}
 * @param changedAt  when it reached this state
 * @param closeNote  absent when whoever closed it was not told that the reporter reads it
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FilingNeedDto(Long id, String typeLabel, String state, String stateLabel, Long changedAt, String closeNote) {

    public static FilingNeedDto from(AssetMaintenanceNeed need) {
        Long changedAt = need.getClosedAt() != null ? need.getClosedAt()
                : need.getStartedAt() != null ? need.getStartedAt() : need.getRaisedAt();
        return new FilingNeedDto(need.getId(), need.getNeedTypeLabel(), need.getState().name(), need.getState().labelFa(), changedAt,
                need.isCloseNoteShared() ? need.getCloseNote() : null);
    }
}
