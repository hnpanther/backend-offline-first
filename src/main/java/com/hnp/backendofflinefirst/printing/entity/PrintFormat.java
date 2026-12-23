package com.hnp.backendofflinefirst.printing.entity;

import com.hnp.backendofflinefirst.printing.domain.PrintFormatKind;
import com.hnp.backendofflinefirst.printing.domain.PrintOwner;
import com.hnp.backendofflinefirst.printing.domain.PrintOwnerType;
import jakarta.persistence.*;
import lombok.Data;

/** One way a form's filings or a template's log sheets may be printed (V78). */
@Entity
@Table(name = "print_formats")
@Data
public class PrintFormat {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Enumerated(EnumType.STRING)
    @Column(name = "owner_type", nullable = false)
    private PrintOwnerType ownerType;
    @Column(name = "form_definition_id")
    private Long formDefinitionId;
    @Column(name = "template_id")
    private Long templateId;
    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false)
    private PrintFormatKind kind;
    @Column(name = "name", nullable = false)
    private String name;
    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder = 0;
    @Column(name = "active", nullable = false)
    private Boolean active = true;
    @Column(name = "created_by_user_id")
    private Long createdByUserId;
    @Column(name = "created_at", nullable = false)
    private Long createdAt;
    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;

    public PrintOwner owner() {
        return new PrintOwner(ownerType, ownerType == PrintOwnerType.FORM ? formDefinitionId : templateId);
    }

    public void setOwner(PrintOwner owner) {
        ownerType = owner.type();
        formDefinitionId = owner.type() == PrintOwnerType.FORM ? owner.id() : null;
        templateId = owner.type() == PrintOwnerType.TEMPLATE ? owner.id() : null;
    }
}
