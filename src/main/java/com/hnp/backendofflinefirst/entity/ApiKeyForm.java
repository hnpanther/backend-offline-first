package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One form whose filings an integration API key may read (V68, {@code api_key_forms}). Only
 * consulted when the key's {@code form_scope} is {@code SELECTED}.
 *
 * <p>A plain row rather than a collection on {@link ApiKey}, like {@link ApiKeyCategory}: no entity
 * in this codebase declares a JPA association (AGENTS.md #192). Written row by row, never with
 * {@code saveAll}, so each form granted or withdrawn is its own audit row (AGENTS.md #193).
 */
@Entity
@Table(name = "api_key_forms")
@IdClass(ApiKeyFormId.class)
@Data
@NoArgsConstructor
public class ApiKeyForm {

    @Id
    @Column(name = "api_key_id")
    private Long apiKeyId;

    @Id
    @Column(name = "form_definition_id")
    private Long formDefinitionId;

    public ApiKeyForm(Long apiKeyId, Long formDefinitionId) {
        this.apiKeyId = apiKeyId;
        this.formDefinitionId = formDefinitionId;
    }
}
